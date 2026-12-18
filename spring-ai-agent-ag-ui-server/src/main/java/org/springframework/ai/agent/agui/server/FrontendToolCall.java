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

import org.jspecify.annotations.Nullable;

/**
 * A call of a frontend tool, a tool of the AG-UI request executed by the client.
 *
 * @param id the id of the tool call, or {@code null} if unknown
 * @param name the name of the tool
 * @param arguments the arguments of the call, as JSON
 * @author Pascal Wilbrink
 * @see FrontendToolCalls
 */
public record FrontendToolCall(@Nullable String id, String name, String arguments) {

}
