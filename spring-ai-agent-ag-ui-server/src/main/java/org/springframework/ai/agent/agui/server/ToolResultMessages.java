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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.agui.community.core.message.AssistantMessage;
import com.agui.community.core.message.Message;
import com.agui.community.core.message.ToolCall;
import com.agui.community.core.message.ToolMessage;
import org.jspecify.annotations.Nullable;

/**
 * The tool messages ending the messages of an AG-UI request, the results of the frontend
 * tool calls of the preceding assistant message, sent by the client to continue the run
 * that called them.
 *
 * @author Pascal Wilbrink
 */
final class ToolResultMessages {

	private ToolResultMessages() {
	}

	/**
	 * Return the id of the run whose frontend tool calls the tool messages ending the
	 * given messages answer, from the id of the assistant message calling the tools, or
	 * {@code null} if the messages do not end with such tool messages.
	 * @param messages the messages of the request
	 * @return the run id
	 */
	static @Nullable String answeredRunId(@Nullable List<Message> messages) {
		int index = answeredMessageIndex(messages);
		return (messages != null && index >= 0) ? Interrupts.runId(messages.get(index).id()) : null;
	}

	/**
	 * Return the results of the frontend tool calls in the tool messages ending the given
	 * messages, by {@link FrontendTools#key(FrontendToolCall) key}: by tool call id, and
	 * by name and arguments for the tool calls whose id was unknown.
	 * @param messages the messages of the request
	 * @return the results, possibly none
	 */
	static FrontendTools.FrontendToolResults results(@Nullable List<Message> messages) {
		Map<String, String> results = new LinkedHashMap<>();
		int index = answeredMessageIndex(messages);
		if (messages == null || index < 0) {
			return new FrontendTools.FrontendToolResults(results);
		}
		Map<String, ToolCall> toolCalls = new LinkedHashMap<>();
		((AssistantMessage) messages.get(index)).toolCalls()
			.forEach(toolCall -> toolCalls.putIfAbsent(toolCall.id(), toolCall));
		for (int i = index + 1; i < messages.size(); i++) {
			ToolMessage toolMessage = (ToolMessage) messages.get(i);
			String result = result(toolMessage);
			results.putIfAbsent(toolMessage.toolCallId(), result);
			ToolCall toolCall = toolCalls.get(toolMessage.toolCallId());
			if (toolCall != null && toolCall.function() != null) {
				results.putIfAbsent(
						FrontendTools.key(new FrontendToolCall(null, toolCall.function().name(),
								(toolCall.function().arguments() != null) ? toolCall.function().arguments() : "")),
						result);
			}
		}
		return new FrontendTools.FrontendToolResults(results);
	}

	/**
	 * Return the result of a tool message: its content, or its error if it has no
	 * content.
	 */
	private static String result(ToolMessage toolMessage) {
		return (toolMessage.content().isEmpty() && toolMessage.error() != null) ? toolMessage.error()
				: toolMessage.content();
	}

	/**
	 * Return the index of the assistant message whose tool calls the tool messages ending
	 * the given messages answer, or {@code -1} if none.
	 */
	private static int answeredMessageIndex(@Nullable List<Message> messages) {
		if (messages == null || messages.isEmpty() || !(messages.get(messages.size() - 1) instanceof ToolMessage)) {
			return -1;
		}
		int index = messages.size() - 1;
		while (index >= 0 && messages.get(index) instanceof ToolMessage) {
			index--;
		}
		if (index >= 0 && messages.get(index) instanceof AssistantMessage assistantMessage
				&& assistantMessage.toolCalls() != null && !assistantMessage.toolCalls().isEmpty()) {
			return index;
		}
		return -1;
	}

}
