// Copyright (c) 2023 - Restate Software, Inc., Restate GmbH
//
// This file is part of the Restate Java SDK,
// which is released under the MIT license.
//
// You can find a copy of the license in file LICENSE in the root
// directory of this repository or package, or at
// https://github.com/restatedev/sdk-java/blob/main/LICENSE
package dev.restate.sdk.springboot.java;

import dev.restate.sdk.WorkflowContext;
import dev.restate.sdk.annotation.Name;
import dev.restate.sdk.annotation.Workflow;
import dev.restate.sdk.springboot.RestateWorkflow;

@RestateWorkflow
@Name("greeterWorkflow")
public class GreeterWorkflow {

  @Workflow
  public String run(WorkflowContext ctx, String person) {
    return "Hello " + person;
  }
}
