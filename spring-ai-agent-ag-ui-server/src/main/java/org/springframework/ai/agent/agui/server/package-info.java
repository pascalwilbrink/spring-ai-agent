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

/**
 * Server-side AG-UI support: expose a Spring AI
 * {@link org.springframework.ai.agent.Agent} to AG-UI frontends with
 * {@link org.springframework.ai.agent.agui.server.AgUiAgentAdapter}, an AG-UI
 * {@code Agent} streaming the events of runs of an agent taking the AG-UI
 * {@code RunAgentInput}, typically an agent of the application wrapped with
 * {@link org.springframework.ai.agent.agui.server.AgUiAgent}.
 */
@NullMarked
package org.springframework.ai.agent.agui.server;

import org.jspecify.annotations.NullMarked;
