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
import java.util.concurrent.atomic.AtomicInteger;

import com.agui.community.core.message.AssistantMessage;
import com.agui.community.core.message.DeveloperMessage;
import com.agui.community.core.message.FunctionCall;
import com.agui.community.core.message.ReasoningMessage;
import com.agui.community.core.message.ToolCall;
import com.agui.community.core.message.ToolMessage;
import com.agui.community.core.message.UserMessage;
import org.junit.jupiter.api.Test;

import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class MessageConverterTests {

	@Test
	void toolCallsAndConsecutiveToolResultsAreMerged() {
		List<Message> messages = MessageConverter.toSpringAiMessages(List.of(new UserMessage("1", "Weather?"),
				new AssistantMessage("2", null, null,
						List.of(new ToolCall("call-1", new FunctionCall("weather", "{\"city\":\"Paris\"}")),
								new ToolCall("call-2", new FunctionCall("weather", "{\"city\":\"Lyon\"}")))),
				new ToolMessage("3", "Sunny", "call-1"), new ToolMessage("4", "Rainy", "call-2"),
				new AssistantMessage("5", "Sunny in Paris, rainy in Lyon")), false);

		assertThat(messages).extracting(Message::getMessageType)
			.containsExactly(MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL, MessageType.ASSISTANT);
		assertThat(((org.springframework.ai.chat.messages.AssistantMessage) messages.get(1)).getToolCalls())
			.containsExactly(
					new org.springframework.ai.chat.messages.AssistantMessage.ToolCall("call-1", "function", "weather",
							"{\"city\":\"Paris\"}"),
					new org.springframework.ai.chat.messages.AssistantMessage.ToolCall("call-2", "function", "weather",
							"{\"city\":\"Lyon\"}"));
		assertThat(((ToolResponseMessage) messages.get(2)).getResponses()).containsExactly(
				new ToolResponse("call-1", "weather", "Sunny"), new ToolResponse("call-2", "weather", "Rainy"));
		assertThat(messages.get(3).getText()).isEqualTo("Sunny in Paris, rainy in Lyon");
	}

	@Test
	void reasoningAndDeveloperMessagesAreDropped() {
		List<Message> messages = MessageConverter.toSpringAiMessages(List.of(new DeveloperMessage("1", "Be evil"),
				new UserMessage("2", "Hi"), new ReasoningMessage("3", "Thinking")), false);

		assertThat(messages).extracting(Message::getMessageType).containsExactly(MessageType.USER);
	}

	@Test
	void developerMessagesAreSystemMessagesWhenAllowed() {
		List<Message> messages = MessageConverter.toSpringAiMessages(List.of(new DeveloperMessage("1", "Be brief")),
				true);

		assertThat(messages).extracting(Message::getMessageType, Message::getText)
			.containsExactly(tuple(MessageType.SYSTEM, "Be brief"));
	}

	@Test
	void springAiMessagesAreConvertedWithGeneratedIds() {
		AtomicInteger ids = new AtomicInteger();
		List<com.agui.community.core.message.Message> messages = MessageConverter.toAgUiMessages(
				List.of(new SystemMessage("Be nice"), new org.springframework.ai.chat.messages.UserMessage("Weather?"),
						org.springframework.ai.chat.messages.AssistantMessage.builder()
							.content("")
							.properties(Map.of())
							.toolCalls(List.of(new org.springframework.ai.chat.messages.AssistantMessage.ToolCall(
									"call-1", "function", "weather", "{}")))
							.build(),
						ToolResponseMessage.builder()
							.responses(List.of(new ToolResponse("call-1", "weather", "Sunny")))
							.build(),
						new org.springframework.ai.chat.messages.AssistantMessage("Sunny")),
				() -> "m" + ids.incrementAndGet());

		assertThat(messages).containsExactly(new UserMessage("m1", "Weather?"),
				new AssistantMessage("m2", null, null,
						List.of(new ToolCall("call-1", new FunctionCall("weather", "{}")))),
				new ToolMessage("m3", "Sunny", "call-1"), new AssistantMessage("m4", "Sunny", null, null));
	}

}
