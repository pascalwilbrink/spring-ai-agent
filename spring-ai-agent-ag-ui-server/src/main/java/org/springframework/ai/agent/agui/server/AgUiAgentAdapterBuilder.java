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

import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;

import com.agui.community.core.agent.RunAgentInput;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.agent.Agent;
import org.springframework.util.Assert;

/**
 * Builder of {@link AgUiAgentAdapter}.
 *
 * @author Pascal Wilbrink
 */
public class AgUiAgentAdapterBuilder {

	private static final String DEFAULT_ERROR_MESSAGE = "The agent run failed";

	private static final String DEFAULT_TOOL_ERROR_MESSAGE = "The tool call failed";

	final Agent<RunAgentInput, ?> delegate;

	boolean modelStreaming = true;

	boolean steps = true;

	Supplier<String> messageIdGenerator = () -> UUID.randomUUID().toString();

	Function<Throwable, String> errorMessageConverter = failure -> DEFAULT_ERROR_MESSAGE;

	Function<Exception, String> toolErrorMessageConverter = failure -> DEFAULT_TOOL_ERROR_MESSAGE;

	@Nullable Executor executor;

	AgUiAgentAdapterBuilder(Agent<RunAgentInput, ?> delegate) {
		Assert.notNull(delegate, "delegate must not be null");
		this.delegate = delegate;
	}

	/**
	 * Set whether the model is asked to stream its responses, so that the text of the
	 * messages is published as it is generated: {@code true} by default.
	 * @param modelStreaming whether the model streams its responses
	 * @return this builder
	 */
	public AgUiAgentAdapterBuilder modelStreaming(boolean modelStreaming) {
		this.modelStreaming = modelStreaming;
		return this;
	}

	/**
	 * Set whether the nodes of graphs and the subagents are published as
	 * {@code STEP_STARTED} and {@code STEP_FINISHED} events, which is the case by
	 * default. Steps are named after their path relative to the delegate of an
	 * {@link AgUiAgent}, like {@code callModel} or {@code researcher/callModel}.
	 * @param steps whether steps are published
	 * @return this builder
	 */
	public AgUiAgentAdapterBuilder steps(boolean steps) {
		this.steps = steps;
		return this;
	}

	/**
	 * Set the generator of the ids of the AG-UI messages, random UUIDs by default.
	 * @param messageIdGenerator the generator of message ids
	 * @return this builder
	 */
	public AgUiAgentAdapterBuilder messageIdGenerator(Supplier<String> messageIdGenerator) {
		Assert.notNull(messageIdGenerator, "messageIdGenerator must not be null");
		this.messageIdGenerator = messageIdGenerator;
		return this;
	}

	/**
	 * Set how the failure of a run is converted to the message of its {@code RUN_ERROR}
	 * event, sent to the client. By default, the message is generic, so that no detail of
	 * the failure, which is logged, is disclosed.
	 * @param errorMessageConverter the converter of failures to error messages
	 * @return this builder
	 */
	public AgUiAgentAdapterBuilder errorMessageConverter(Function<Throwable, String> errorMessageConverter) {
		Assert.notNull(errorMessageConverter, "errorMessageConverter must not be null");
		this.errorMessageConverter = errorMessageConverter;
		return this;
	}

	/**
	 * Set how the failure of a tool call is converted to the content of its
	 * {@code TOOL_CALL_RESULT} event, sent to the client. By default, the content is
	 * generic, so that no detail of the failure is disclosed, even if the failure is
	 * turned into the result sent to the model, like the one of a {@code @Tool} method.
	 * @param toolErrorMessageConverter the converter of tool call failures to error
	 * messages
	 * @return this builder
	 */
	public AgUiAgentAdapterBuilder toolErrorMessageConverter(Function<Exception, String> toolErrorMessageConverter) {
		Assert.notNull(toolErrorMessageConverter, "toolErrorMessageConverter must not be null");
		this.toolErrorMessageConverter = toolErrorMessageConverter;
		return this;
	}

	/**
	 * Set the executor reading the events of the runs, a thread per run being busy while
	 * it runs: by default, a virtual thread per run on Java 21+, or else cached platform
	 * threads.
	 * @param executor the executor reading the events of the runs
	 * @return this builder
	 */
	public AgUiAgentAdapterBuilder executor(Executor executor) {
		Assert.notNull(executor, "executor must not be null");
		this.executor = executor;
		return this;
	}

	/**
	 * Build the {@link AgUiAgentAdapter}.
	 * @return the adapter
	 */
	public AgUiAgentAdapter build() {
		return new AgUiAgentAdapter(this);
	}

}
