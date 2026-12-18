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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.agui.community.core.message.DeveloperMessage;
import com.agui.community.core.message.FunctionCall;
import com.agui.community.core.message.ReasoningMessage;
import com.agui.community.core.message.ToolCall;
import com.agui.community.core.message.ToolMessage;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;
import org.springframework.ai.chat.messages.UserMessage;

/**
 * Conversion of the messages of an AG-UI request to Spring AI messages.
 *
 * @author Pascal Wilbrink
 */
final class MessageConverter {

	private static final String FUNCTION_TYPE = "function";

	private MessageConverter() {
	}

	/**
	 * Convert AG-UI messages to Spring AI messages.
	 * <p>
	 * Consecutive tool messages are merged into a single {@link ToolResponseMessage},
	 * named after the tool calls of the preceding assistant messages. Reasoning messages
	 * are dropped, and so are system and developer messages unless they are allowed,
	 * since they would let the client change the instructions of the agent.
	 * @param messages the AG-UI messages
	 * @param systemMessagesAllowed whether system and developer messages are kept, as
	 * system messages
	 * @return the Spring AI messages
	 */
	static List<Message> toSpringAiMessages(List<com.agui.community.core.message.Message> messages,
			boolean systemMessagesAllowed) {
		List<Message> result = new ArrayList<>(messages.size());
		Map<String, String> toolNames = new HashMap<>();
		List<ToolResponse> toolResponses = new ArrayList<>();
		for (com.agui.community.core.message.Message message : messages) {
			if (message instanceof ToolMessage toolMessage) {
				String name = toolNames.getOrDefault(toolMessage.toolCallId(), "");
				toolResponses.add(new ToolResponse(toolMessage.toolCallId(), name, toolMessage.content()));
				continue;
			}
			flushToolResponses(toolResponses, result);
			if (message instanceof com.agui.community.core.message.UserMessage userMessage) {
				result.add(new UserMessage(userMessage.content()));
			}
			else if (message instanceof com.agui.community.core.message.AssistantMessage assistantMessage) {
				result.add(toAssistantMessage(assistantMessage, toolNames));
			}
			else if (message instanceof com.agui.community.core.message.SystemMessage
					|| message instanceof DeveloperMessage) {
				if (systemMessagesAllowed) {
					result.add(new SystemMessage(message.content()));
				}
			}
			else if (!(message instanceof ReasoningMessage)) {
				throw new IllegalArgumentException("Unsupported AG-UI message " + message.getClass().getName());
			}
		}
		flushToolResponses(toolResponses, result);
		return result;
	}

	/**
	 * Convert Spring AI messages to AG-UI messages, with generated ids.
	 * <p>
	 * Each response of a {@link ToolResponseMessage} is a tool message, and system
	 * messages, holding the instructions of the agent, are dropped.
	 * @param messages the Spring AI messages
	 * @param idGenerator the generator of message ids
	 * @return the AG-UI messages
	 */
	static List<com.agui.community.core.message.Message> toAgUiMessages(List<Message> messages,
			Supplier<String> idGenerator) {
		List<com.agui.community.core.message.Message> result = new ArrayList<>(messages.size());
		for (Message message : messages) {
			if (message instanceof UserMessage userMessage) {
				result.add(new com.agui.community.core.message.UserMessage(idGenerator.get(), text(userMessage)));
			}
			else if (message instanceof AssistantMessage assistantMessage) {
				List<ToolCall> toolCalls = new ArrayList<>(assistantMessage.getToolCalls().size());
				for (AssistantMessage.ToolCall toolCall : assistantMessage.getToolCalls()) {
					toolCalls.add(new ToolCall(toolCall.id(), new FunctionCall(toolCall.name(), toolCall.arguments())));
				}
				String text = assistantMessage.getText();
				result.add(new com.agui.community.core.message.AssistantMessage(idGenerator.get(),
						(text != null && !text.isEmpty()) ? text : null, null, toolCalls.isEmpty() ? null : toolCalls));
			}
			else if (message instanceof ToolResponseMessage toolResponseMessage) {
				for (ToolResponse response : toolResponseMessage.getResponses()) {
					result.add(new ToolMessage(idGenerator.get(), response.responseData(), response.id()));
				}
			}
		}
		return result;
	}

	private static String text(Message message) {
		return (message.getText() != null) ? message.getText() : "";
	}

	private static AssistantMessage toAssistantMessage(com.agui.community.core.message.AssistantMessage message,
			Map<String, String> toolNames) {
		List<AssistantMessage.ToolCall> toolCalls = new ArrayList<>(message.toolCalls().size());
		for (ToolCall toolCall : message.toolCalls()) {
			String name = toolCall.function().name();
			toolNames.put(toolCall.id(), name);
			toolCalls.add(
					new AssistantMessage.ToolCall(toolCall.id(), FUNCTION_TYPE, name, toolCall.function().arguments()));
		}
		AssistantMessage.Builder<?> builder = AssistantMessage.builder().toolCalls(toolCalls);
		String content = message.content();
		if (content != null) {
			builder.content(content);
		}
		return builder.build();
	}

	private static void flushToolResponses(List<ToolResponse> toolResponses, List<Message> result) {
		if (!toolResponses.isEmpty()) {
			result.add(ToolResponseMessage.builder().responses(List.copyOf(toolResponses)).build());
			toolResponses.clear();
		}
	}

}
