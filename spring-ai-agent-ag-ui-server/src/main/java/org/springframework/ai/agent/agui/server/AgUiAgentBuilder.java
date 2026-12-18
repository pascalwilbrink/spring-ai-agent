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
import java.util.function.BiFunction;

import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.message.Message;
import com.agui.community.core.message.UserMessage;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.ai.agent.AbstractAgentBuilder;
import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.ExecutionContext;
import org.springframework.core.ResolvableType;
import org.springframework.util.Assert;

/**
 * Builder of {@link AgUiAgent}.
 *
 * @param <I> the input type of the delegate
 * @param <O> the output type of the delegate
 * @author Pascal Wilbrink
 */
public class AgUiAgentBuilder<I, O> extends AbstractAgentBuilder<AgUiAgentBuilder<I, O>> {

	private static final JsonMapper JSON_MAPPER = new JsonMapper();

	final Agent<I, O> delegate;

	HistoryMode historyMode = HistoryMode.CLIENT;

	boolean systemMessagesAllowed;

	private @Nullable BiFunction<RunAgentInput, ExecutionContext, I> inputConverter;

	private @Nullable BiFunction<O, ExecutionContext, Object> outputConverter;

	AgUiAgentBuilder(Agent<I, O> delegate) {
		Assert.notNull(delegate, "delegate must not be null");
		this.delegate = delegate;
	}

	/**
	 * Set where the conversation history comes from, {@link HistoryMode#CLIENT the
	 * client} by default.
	 * @param historyMode the history mode
	 * @return this builder
	 */
	public AgUiAgentBuilder<I, O> historyMode(HistoryMode historyMode) {
		Assert.notNull(historyMode, "historyMode must not be null");
		this.historyMode = historyMode;
		return self();
	}

	/**
	 * Set whether the system and developer messages sent by the client are kept in the
	 * conversation, which lets the client change the instructions of the agent: they are
	 * dropped by default.
	 * @param systemMessagesAllowed whether system and developer messages are kept
	 * @return this builder
	 */
	public AgUiAgentBuilder<I, O> systemMessagesAllowed(boolean systemMessagesAllowed) {
		this.systemMessagesAllowed = systemMessagesAllowed;
		return self();
	}

	/**
	 * Set how the AG-UI request is converted to the input of the delegate. By default,
	 * the content of the last message, which must be a user message, is the input of a
	 * delegate taking a {@code String}, or else is read as JSON.
	 * @param inputConverter the input converter
	 * @return this builder
	 */
	public AgUiAgentBuilder<I, O> inputConverter(BiFunction<RunAgentInput, ExecutionContext, I> inputConverter) {
		Assert.notNull(inputConverter, "inputConverter must not be null");
		this.inputConverter = inputConverter;
		return self();
	}

	/**
	 * Set how the output of the delegate is converted to the result of the AG-UI run,
	 * serialized as JSON. By default, the output is the result.
	 * @param outputConverter the output converter
	 * @return this builder
	 */
	public AgUiAgentBuilder<I, O> outputConverter(BiFunction<O, ExecutionContext, Object> outputConverter) {
		Assert.notNull(outputConverter, "outputConverter must not be null");
		this.outputConverter = outputConverter;
		return self();
	}

	/**
	 * Build the {@link AgUiAgent}.
	 * @return the agent
	 */
	public Agent<RunAgentInput, Object> build() {
		return new AgUiAgent<>(this);
	}

	BiFunction<RunAgentInput, ExecutionContext, I> inputConverter() {
		return (this.inputConverter != null) ? this.inputConverter : this::defaultInputConverter;
	}

	BiFunction<O, ExecutionContext, Object> outputConverter() {
		return (this.outputConverter != null) ? this.outputConverter : (output, context) -> output;
	}

	@SuppressWarnings("unchecked")
	private I defaultInputConverter(RunAgentInput input, ExecutionContext context) {
		List<Message> messages = input.messages();
		if (messages.isEmpty() || !(messages.get(messages.size() - 1) instanceof UserMessage userMessage)) {
			// Provide your own inputConverter to support these cases
			throw new IllegalArgumentException("Default conversion requires the last message of AG-UI run "
					+ input.runId() + " to be a user message");
		}
		ResolvableType inputType = ResolvableType.forType(this.delegate.getInputType());
		if (String.class.equals(inputType.resolve())) {
			return (I) userMessage.content();
		}
		return JSON_MAPPER.readValue(userMessage.content(), JSON_MAPPER.constructType(inputType.getType()));
	}

}
