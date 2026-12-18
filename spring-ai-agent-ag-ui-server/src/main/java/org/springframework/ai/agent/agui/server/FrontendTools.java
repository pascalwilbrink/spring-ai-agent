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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.agui.community.core.tool.Tool;
import com.agui.community.core.tool.ToolParameters;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.agent.AttributeKey;
import org.springframework.ai.agent.ExecutionContext;
import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.ModelExecutionContext;
import org.springframework.ai.agent.model.ModelCallInterceptor;
import org.springframework.ai.agent.serialization.SerializableStorage;
import org.springframework.ai.agent.tools.ToolCallInterceptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.core.ParameterizedTypeReference;

/**
 * The frontend tools of an AG-UI request, the tools executed by the client, offered to
 * the model calls of the delegate of an {@link AgUiAgent}, including the ones of its
 * subgraphs, but not the ones of its subagents, which have their own conversation.
 * <p>
 * Calling a frontend tool interrupts the run with a {@link FrontendToolCall}, and the run
 * is resumed with the result of the tool. A tool of the agent takes precedence over a
 * frontend tool with the same name. Only agents running the model with a
 * {@link ModelExecutionContext}, like graph agents, support frontend tools.
 *
 * @author Pascal Wilbrink
 */
final class FrontendTools {

	/**
	 * The attribute holding the frontend tools of the run.
	 */
	static final AttributeKey<FrontendTools> KEY = AttributeKey.of("agui.frontendTools", FrontendTools.class);

	private static final SerializableStorage.Key<RoundResults> RESULTS_KEY = new SerializableStorage.Key<>(
			"agui.frontendToolResults", new ParameterizedTypeReference<>() {
			});

	private static final ParameterizedTypeReference<Object> RESUME_TYPE_REF = new ParameterizedTypeReference<>() {
	};

	private final ExecutionContext agentContext;

	private final Map<String, Tool> tools = new LinkedHashMap<>();

	/**
	 * Create the frontend tools of an AG-UI request.
	 * @param agentContext the context of the {@link AgUiAgent}
	 * @param tools the tools of the request
	 */
	FrontendTools(ExecutionContext agentContext, @Nullable List<Tool> tools) {
		this.agentContext = agentContext;
		if (tools != null) {
			for (Tool tool : tools) {
				this.tools.putIfAbsent(tool.name(), tool);
			}
		}
	}

	/**
	 * Return the frontend tools available in the given context, an empty map if none.
	 */
	private static Map<String, Tool> available(ExecutionContext context) {
		FrontendTools frontendTools = context.getAttribute(KEY);
		if (frontendTools == null || frontendTools.tools.isEmpty() || !frontendTools.appliesTo(context)) {
			return Map.of();
		}
		Set<String> agentTools = new HashSet<>();
		for (ToolCallback callback : ((ModelExecutionContext) context).getToolCallbacks()) {
			agentTools.add(callback.getToolDefinition().name());
		}
		Map<String, Tool> result = new LinkedHashMap<>(frontendTools.tools);
		result.keySet().removeAll(agentTools);
		return result;
	}

	/**
	 * Whether the given context is the one of the delegate, or of one of its subgraphs,
	 * sharing its conversation.
	 */
	private boolean appliesTo(ExecutionContext context) {
		if (!(context instanceof ModelExecutionContext)) {
			return false;
		}
		ExecutionContext delegateContext = context;
		while (delegateContext.getParent() != null && delegateContext.getParent() != this.agentContext) {
			delegateContext = delegateContext.getParent();
		}
		return delegateContext.getParent() == this.agentContext
				&& delegateContext.getConversation() == context.getConversation();
	}

	/**
	 * Return the key identifying the given frontend tool call in a round of tool calls,
	 * its id if known.
	 * @param toolCall the tool call
	 * @return the key
	 */
	static String key(FrontendToolCall toolCall) {
		return (toolCall.id() != null) ? toolCall.id() : toolCall.name() + '\n' + toolCall.arguments();
	}

	/**
	 * Return the calls of frontend tools requested by the last assistant message, the
	 * ones of the current round of tool calls.
	 */
	private static List<FrontendToolCall> roundToolCalls(ExecutionContext context, Set<String> frontendToolNames) {
		List<Message> messages = context.getConversation().getMessages();
		for (int i = messages.size() - 1; i >= 0; i--) {
			if (messages.get(i) instanceof AssistantMessage assistantMessage) {
				List<FrontendToolCall> toolCalls = new ArrayList<>();
				for (AssistantMessage.ToolCall toolCall : assistantMessage.getToolCalls()) {
					if (frontendToolNames.contains(toolCall.name())) {
						toolCalls.add(new FrontendToolCall(toolCall.id(), toolCall.name(), toolCall.arguments()));
					}
				}
				return toolCalls;
			}
		}
		return List.of();
	}

	/**
	 * Return the result of a frontend tool call, the given resume value, or its JSON if
	 * it is not a {@code String}.
	 */
	static String toResult(Object value, ExecutionContext context) {
		return (value instanceof String text) ? text : context.getJsonMapper().writeValueAsString(value);
	}

	/**
	 * Offer the frontend tools to the model.
	 */
	static final class ModelInterceptor implements ModelCallInterceptor {

		@Override
		public ChatResponse aroundModelCall(Joinpoint jp, Prompt prompt, ExecutionContext context) {
			Map<String, Tool> available = available(context);
			if (available.isEmpty()) {
				return jp.proceed(prompt, context);
			}
			ChatOptions options = prompt.getOptions();
			List<ToolCallback> callbacks = new ArrayList<>();
			if (options instanceof ToolCallingChatOptions toolOptions) {
				callbacks.addAll(toolOptions.getToolCallbacks());
			}
			Set<String> names = new HashSet<>();
			callbacks.forEach(callback -> names.add(callback.getToolDefinition().name()));
			for (Tool tool : available.values()) {
				if (names.add(tool.name())) {
					callbacks.add(new FrontendToolCallback(tool, context));
				}
			}
			ChatOptions withTools;
			if (options instanceof ToolCallingChatOptions toolOptions) {
				withTools = toolOptions.mutate().toolCallbacks(callbacks).build();
			}
			else if (options != null) {
				withTools = ToolCallingChatOptions.builder()
					.combineWith(options.mutate())
					.toolCallbacks(callbacks)
					.build();
			}
			else {
				withTools = ToolCallingChatOptions.builder().toolCallbacks(callbacks).build();
			}
			return jp.proceed(prompt.mutate().chatOptions(withTools).build(), context);
		}

	}

	/**
	 * Interrupt the run when the model calls frontend tools, with the
	 * {@link FrontendToolCalls} of the round of tool calls waiting for their result, and
	 * return their results when resuming.
	 */
	static final class ToolInterceptor implements ToolCallInterceptor {

		@Override
		public String aroundToolCall(Joinpoint jp, String name, String arguments, ExecutionContext context) {
			Map<String, Tool> available = available(context);
			if (!available.containsKey(name)) {
				return jp.proceed(name, arguments, context);
			}
			List<FrontendToolCall> toolCalls = new ArrayList<>(roundToolCalls(context, available.keySet()));
			int round = context.getConversation().getMessages().size();
			SerializableStorage storage = context.getStorage();
			RoundResults results = storage.getOrNull(RESULTS_KEY);
			if (results == null || results.round() != round) {
				// The first frontend tool call of the round, resuming the run or not
				results = new RoundResults(round, new LinkedHashMap<>(), new HashSet<>());
				storage.set(RESULTS_KEY, results);
				Object value = context.consumeResumeValue(RESUME_TYPE_REF);
				if (value instanceof FrontendToolResults toolResults) {
					results.results().putAll(toolResults.results());
				}
				else if (value != null) {
					results.results().put(key(current(toolCalls, results, name, arguments)), toResult(value, context));
				}
			}
			FrontendToolCall current = current(toolCalls, results, name, arguments);
			if (!toolCalls.contains(current)) {
				toolCalls.add(current);
			}
			String result = results.results().get(key(current));
			if (result == null) {
				List<FrontendToolCall> pending = new ArrayList<>();
				for (FrontendToolCall toolCall : toolCalls) {
					if (!results.results().containsKey(key(toolCall))) {
						pending.add(toolCall);
					}
				}
				throw new InteractionRequiredException(new FrontendToolCalls(pending), context.getRunId(),
						context.getPath() + name);
			}
			results.returned().add(key(current));
			return result;
		}

		/**
		 * Return the tool call of the round being executed, the first one with the given
		 * name and arguments whose result was not returned yet.
		 */
		private static FrontendToolCall current(List<FrontendToolCall> toolCalls, RoundResults results, String name,
				String arguments) {
			for (FrontendToolCall toolCall : toolCalls) {
				if (toolCall.name().equals(name) && toolCall.arguments().equals(arguments)
						&& !results.returned().contains(key(toolCall))) {
					return toolCall;
				}
			}
			// Not requested by the model, for example by an interceptor
			return new FrontendToolCall(null, name, arguments);
		}

	}

	/**
	 * The resume value of a run interrupted by {@link FrontendToolCalls}, with the
	 * results of the tool calls by {@link #key(FrontendToolCall) key}.
	 */
	record FrontendToolResults(Map<String, String> results) {

	}

	/**
	 * The results of the frontend tools of a round of tool calls, identified by the size
	 * of the conversation, and the keys of the ones returned.
	 */
	record RoundResults(int round, Map<String, String> results, Set<String> returned) {

	}

	/**
	 * The definition of a frontend tool offered to the model, which cannot be called.
	 */
	private static final class FrontendToolCallback implements ToolCallback {

		private final ToolDefinition definition;

		FrontendToolCallback(Tool tool, ExecutionContext context) {
			ToolParameters parameters = tool.parameters();
			Map<String, Object> schema = new LinkedHashMap<>();
			schema.put("type", (parameters != null && parameters.type() != null) ? parameters.type() : "object");
			schema.put("properties",
					(parameters != null && parameters.properties() != null) ? parameters.properties() : Map.of());
			if (parameters != null && parameters.required() != null && !parameters.required().isEmpty()) {
				schema.put("required", parameters.required());
			}
			this.definition = ToolDefinition.builder()
				.name(tool.name())
				.description((tool.description() != null) ? tool.description() : tool.name())
				.inputSchema(context.getJsonMapper().writeValueAsString(schema))
				.build();
		}

		@Override
		public ToolDefinition getToolDefinition() {
			return this.definition;
		}

		@Override
		public String call(String toolInput) {
			throw new UnsupportedOperationException(
					"Frontend tool '" + this.definition.name() + "' is executed by the AG-UI client");
		}

	}

}
