// Copyright (c) 2023 - Restate Software, Inc., Restate GmbH
//
// This file is part of the Restate Java SDK,
// which is released under the MIT license.
//
// You can find a copy of the license in file LICENSE in the root
// directory of this repository or package, or at
// https://github.com/restatedev/sdk-java/blob/main/LICENSE
package dev.restate.sdk.core;

import static dev.restate.sdk.core.legacy.ProtoUtils.*;
import static org.assertj.core.api.Assertions.assertThat;

import dev.restate.common.Slice;
import dev.restate.common.function.ThrowingConsumer;
import dev.restate.sdk.Context;
import dev.restate.sdk.HandlerRunner;
import dev.restate.sdk.endpoint.Endpoint;
import dev.restate.sdk.endpoint.HeadersAccessor;
import dev.restate.sdk.endpoint.definition.HandlerDefinition;
import dev.restate.sdk.endpoint.definition.HandlerType;
import dev.restate.sdk.endpoint.definition.ServiceDefinition;
import dev.restate.sdk.endpoint.definition.ServiceType;
import dev.restate.serde.Serde;
import dev.restate.serde.SerdeFactory;
import io.smallrye.mutiny.helpers.test.AssertSubscriber;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JavaInvocationCloseTest {
  private final ExecutorService core = Executors.newSingleThreadExecutor();

  @AfterEach
  void stopCore() {
    core.shutdownNow();
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void interruptsRunningWorkOnStreamClose(boolean insideRun) throws Exception {
    ExecutorService workers = Executors.newFixedThreadPool(2);
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch interrupted = new CountDownLatch(1);
    Runnable work =
        () -> {
          entered.countDown();
          try {
            release.await();
          } catch (InterruptedException expected) {
            interrupted.countDown();
          }
        };

    try {
      var subscriber =
          start(
              workers,
              ctx -> {
                if (insideRun) {
                  ctx.run("blocked", work::run);
                } else {
                  work.run();
                }
              });
      assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
      core.submit(subscriber::cancel).get(5, TimeUnit.SECONDS);
      assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
    } finally {
      release.countDown();
      workers.shutdown();
      if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
        workers.shutdownNow();
      }
    }
  }

  @Test
  void queuedHandlerDoesNotStartAfterStreamClose() throws Exception {
    var queue = new ArrayBlockingQueue<Runnable>(1);
    var started = new AtomicBoolean();
    var subscriber = start(queue::add, ctx -> started.set(true));
    Runnable handler = queue.poll(5, TimeUnit.SECONDS);
    assertThat(handler).isNotNull();
    core.submit(subscriber::cancel).get(5, TimeUnit.SECONDS);
    handler.run();
    assertThat(started.get()).isFalse();
  }

  @Test
  void queuedRunDoesNotStartAfterStreamClose() throws Exception {
    var queue = new ArrayBlockingQueue<Runnable>(1);
    var started = new AtomicBoolean();
    var worker = Executors.newSingleThreadExecutor();
    try {
      var subscriber = start(queue::add, ctx -> ctx.run("queued", () -> started.set(true)));
      var handler = queue.poll(5, TimeUnit.SECONDS);
      assertThat(handler).isNotNull();
      var finished = worker.submit(handler);
      var run = queue.poll(5, TimeUnit.SECONDS);
      assertThat(run).isNotNull();
      core.submit(subscriber::cancel).get(5, TimeUnit.SECONDS);
      run.run();
      assertThat(started.get()).isFalse();
      finished.get(5, TimeUnit.SECONDS);
    } finally {
      worker.shutdownNow();
    }
  }

  private AssertSubscriber<Slice> start(Executor workers, ThrowingConsumer<Context> action)
      throws Exception {
    var definition =
        HandlerDefinition.of(
            "run",
            HandlerType.SHARED,
            Serde.VOID,
            Serde.VOID,
            HandlerRunner.of(
                action, SerdeFactory.NOOP, HandlerRunner.Options.withExecutor(workers)));
    var endpoint =
        Endpoint.builder()
            .bind(ServiceDefinition.of("CloseTest", ServiceType.SERVICE, List.of(definition)))
            .build();
    return core.submit(
            () -> {
              var processor =
                  EndpointRequestHandler.create(endpoint)
                      .processorForRequest(
                          "/invoke/CloseTest/run",
                          HeadersAccessor.wrap(
                              Map.of("content-type", serviceProtocolContentTypeHeader())),
                          EndpointRequestHandler.LoggingContextSetter.THREAD_LOCAL_INSTANCE,
                          core,
                          true);
              var subscriber = AssertSubscriber.<Slice>create(Long.MAX_VALUE);
              processor.subscribe(subscriber);
              processor.onNext(encodeMessageToSlice(startMessage(1)));
              processor.onNext(encodeMessageToSlice(inputCmd()));
              return subscriber;
            })
        .get(5, TimeUnit.SECONDS);
  }
}
