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

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

import org.springframework.ai.agent.AgentEvent;
import org.springframework.ai.chat.messages.Message;

/**
 * Events published by an {@link AgUiAgent}, translated to AG-UI events by an
 * {@link AgUiAgentAdapter}.
 *
 * @author Pascal Wilbrink
 */
interface AgUiRunEvent extends AgentEvent {

	/**
	 * The shared state of the run changed, see {@link AgUiRun#setState(Object)}.
	 *
	 * @param path the path of the context of the {@link AgUiAgent}
	 * @param state the new state
	 */
	record StateChanged(String path, JsonNode state) implements AgUiRunEvent {

	}

	/**
	 * An application-defined event, see
	 * {@link AgUiRun#publishCustomEvent(String, Object)}.
	 *
	 * @param path the path of the context of the {@link AgUiAgent}
	 * @param name the name of the event
	 * @param value the value of the event
	 */
	record Custom(String path, String name, @Nullable Object value) implements AgUiRunEvent {

	}

	/**
	 * The messages of the conversation, replacing the ones of the client.
	 *
	 * @param path the path of the context of the {@link AgUiAgent}
	 * @param messages the messages
	 */
	record MessagesSnapshot(String path, List<Message> messages) implements AgUiRunEvent {

	}

}
