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
import java.util.Map;

import com.agui.community.core.message.AssistantMessage;
import com.agui.community.core.message.FunctionCall;
import com.agui.community.core.message.Message;
import com.agui.community.core.message.ToolCall;
import com.agui.community.core.message.ToolMessage;
import com.agui.community.core.message.UserMessage;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link ToolResultMessages}.
 *
 * @author Pascal Wilbrink
 */
class ToolResultMessagesTests {

	private static final AssistantMessage TOOL_CALLS = new AssistantMessage("run-1#m1", null, null,
			List.of(new ToolCall("call-1", new FunctionCall("confirm", "{\"q\":1}")),
					new ToolCall("call-2", new FunctionCall("confirm", "{\"q\":2}"))));

	@Test
	void toolMessagesEndingTheMessagesAnswerTheRunOfTheAssistantMessage() {
		List<Message> messages = List.of(new UserMessage("1", "Hi"), TOOL_CALLS, new ToolMessage("2", "yes", "call-1"),
				new ToolMessage("3", "", "call-2", "Denied"));

		assertThat(ToolResultMessages.answeredRunId(messages)).isEqualTo("run-1");
		assertThat(ToolResultMessages.results(messages).results()).isEqualTo(Map.of("call-1", "yes",
				"confirm\n{\"q\":1}", "yes", "call-2", "Denied", "confirm\n{\"q\":2}", "Denied"));
	}

	@Test
	void messagesNotEndingWithToolMessagesAnswerNothing() {
		List<Message> messages = List.of(new UserMessage("1", "Hi"), TOOL_CALLS, new ToolMessage("2", "yes", "call-1"),
				new UserMessage("3", "And?"));

		assertThat(ToolResultMessages.answeredRunId(messages)).isNull();
		assertThat(ToolResultMessages.results(messages).results()).isEmpty();
		assertThat(ToolResultMessages.answeredRunId(null)).isNull();
		assertThat(ToolResultMessages.answeredRunId(List.of(new ToolMessage("2", "yes", "call-1")))).isNull();
	}

	@Test
	void assistantMessageOfAnotherServerIdentifiesNoRun() {
		List<Message> messages = List.of(new AssistantMessage("m1", null, null, TOOL_CALLS.toolCalls()),
				new ToolMessage("2", "yes", "call-1"));

		assertThat(ToolResultMessages.answeredRunId(messages)).isNull();
	}

}
