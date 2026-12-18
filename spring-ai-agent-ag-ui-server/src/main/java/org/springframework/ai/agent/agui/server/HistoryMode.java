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

/**
 * Where the conversation history of an {@link AgUiAgent} comes from.
 *
 * @author Pascal Wilbrink
 * @see AgUiAgentBuilder#historyMode(HistoryMode)
 */
public enum HistoryMode {

	/**
	 * The history is the one sent by the AG-UI client with each request: the conversation
	 * of the run is reset with the messages of the request, up to and excluding the last
	 * user message, from which the input of the agent is derived.
	 * <p>
	 * A {@code SessionFeature} must not be enabled in this mode, since the conversation
	 * it restores is replaced.
	 */
	CLIENT,

	/**
	 * The history is kept on the server, typically by a {@code SessionFeature} keyed by
	 * the AG-UI thread id, so the messages of the request are ignored, except for the
	 * input of the agent.
	 */
	SERVER

}
