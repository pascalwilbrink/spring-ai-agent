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
import com.agui.community.core.interrupt.Interrupt;
import com.agui.community.core.interrupt.Resume;
import com.agui.community.core.interrupt.ResumeStatus;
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

	/**
	 * The default resume value of a cancelled interrupt.
	 */
	static final String CANCELLED = "The user cancelled the request";

	private static final JsonMapper JSON_MAPPER = new JsonMapper();

	final Agent<I, O> delegate;

	HistoryMode historyMode = HistoryMode.CLIENT;

	boolean systemMessagesAllowed;

	private @Nullable BiFunction<RunAgentInput, ExecutionContext, I> inputConverter;

	private @Nullable BiFunction<O, ExecutionContext, Object> outputConverter;

	private BiFunction<Object, ExecutionContext, Interrupt> interruptConverter = (payload, context) -> Interrupts.of("",
			payload);

	private @Nullable Boolean messagesSnapshot;

	private BiFunction<Resume, ExecutionContext, Object> resumeValueConverter = AgUiAgentBuilder::defaultResumeValue;

	AgUiAgentBuilder(Agent<I, O> delegate) {
		Assert.notNull(delegate, "delegate must not be null");
		this.delegate = delegate;
		interceptor(new FrontendTools.ModelInterceptor());
		interceptor(new FrontendTools.ToolInterceptor());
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
	 * Set how the payload of an
	 * {@link org.springframework.ai.agent.InteractionRequiredException} thrown by the
	 * delegate is converted to the AG-UI interrupt finishing the run, whose id is
	 * replaced by one identifying the interrupted run. The payload of the interruption by
	 * frontend tool calls, {@link FrontendToolCalls}, is converted to an interrupt per
	 * {@link FrontendToolCall}. By default, a {@link FrontendToolCall} is a
	 * {@code tool_call} interrupt with its id as tool call id, and the name and the
	 * arguments of the tool as metadata, a {@code String} is the message of an
	 * {@code input_required} interrupt, an {@link Interrupt} is kept, and other payloads
	 * are the metadata of an {@code input_required} interrupt.
	 * @param interruptConverter the interrupt converter
	 * @return this builder
	 */
	public AgUiAgentBuilder<I, O> interruptConverter(
			BiFunction<Object, ExecutionContext, Interrupt> interruptConverter) {
		Assert.notNull(interruptConverter, "interruptConverter must not be null");
		this.interruptConverter = interruptConverter;
		return self();
	}

	/**
	 * Set how the resume entry of the AG-UI request resuming an interrupted run is
	 * converted to the resume value of the delegate, for example the answer expected by
	 * an interrupt node. By default, the resume value is the payload of a resolved
	 * interrupt, deserialized from JSON to maps, lists and scalar values, or an empty
	 * string without payload, and a message telling that the user cancelled the request
	 * for a cancelled interrupt. The result of a frontend tool call is the resume value
	 * of its interrupt, or its JSON if it is not a {@code String}.
	 * @param resumeValueConverter the resume value converter
	 * @return this builder
	 */
	public AgUiAgentBuilder<I, O> resumeValueConverter(
			BiFunction<Resume, ExecutionContext, Object> resumeValueConverter) {
		Assert.notNull(resumeValueConverter, "resumeValueConverter must not be null");
		this.resumeValueConverter = resumeValueConverter;
		return self();
	}

	/**
	 * Set whether the conversation is published as a {@code MESSAGES_SNAPSHOT} event when
	 * the delegate completes, replacing the messages of the client: by default, with the
	 * {@link HistoryMode#SERVER server history mode} only, so that the client gets the
	 * conversation kept by the server, compacted for example.
	 * @param messagesSnapshot whether the conversation is published
	 * @return this builder
	 */
	public AgUiAgentBuilder<I, O> messagesSnapshot(boolean messagesSnapshot) {
		this.messagesSnapshot = messagesSnapshot;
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

	BiFunction<Object, ExecutionContext, Interrupt> interruptConverter() {
		return this.interruptConverter;
	}

	boolean messagesSnapshot() {
		return (this.messagesSnapshot != null) ? this.messagesSnapshot : this.historyMode == HistoryMode.SERVER;
	}

	BiFunction<Resume, ExecutionContext, Object> resumeValueConverter() {
		return this.resumeValueConverter;
	}

	private static Object defaultResumeValue(Resume resume, ExecutionContext context) {
		if (resume.status() == ResumeStatus.CANCELLED) {
			return CANCELLED;
		}
		return (resume.payload() != null) ? resume.payload() : "";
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
