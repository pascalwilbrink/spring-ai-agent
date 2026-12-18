/*
 * Copyright 2023-present the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springframework.ai.agent.agui.server;

import java.util.List;

/**
 * The payload of the interruption of a run calling frontend tools, the tools of the AG-UI
 * request executed by the client: the frontend tool calls of a round of tool calls still
 * waiting for their result. Each of them is an interrupt of the AG-UI run, which is
 * resumed with their results.
 *
 * @param toolCalls the tool calls waiting for their result
 * @author Pascal Wilbrink
 * @see AgUiAgentBuilder#interruptConverter(java.util.function.BiFunction)
 */
public record FrontendToolCalls(List<FrontendToolCall> toolCalls) {

}
