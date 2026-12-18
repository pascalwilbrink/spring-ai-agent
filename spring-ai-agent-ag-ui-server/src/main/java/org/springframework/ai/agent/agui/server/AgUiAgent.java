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

import org.springframework.ai.agent.AbstractAgent;
import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.ExecutionContext;
import org.springframework.core.ParameterizedTypeReference;

/**
 * An {@link Agent} taking the {@link RunAgentInput} of an AG-UI request, which runs a
 * delegate agent working with the types of the application: the request is converted to
 * the input of the delegate, and its output to the result of the AG-UI run.
 * <p>
 * With the default {@link HistoryMode#CLIENT client history mode}, the conversation of
 * the run is reset with the messages of the request, up to and excluding the last user
 * message. Conversions are done with the
 * {@link AgUiAgentBuilder#inputConverter(BiFunction) input converter}, converting the
 * text of the last user message by default, and the
 * {@link AgUiAgentBuilder#outputConverter(BiFunction) output converter}, keeping the
 * output as is by default.
 * <p>
 * The delegate runs as a subagent, so run-level features, like a {@code SessionFeature}
 * with the {@link HistoryMode#SERVER server history mode}, are enabled on this agent.
 *
 * @param <I> the input type of the delegate
 * @param <O> the output type of the delegate
 * @author Pascal Wilbrink
 * @see #builder(Agent)
 * @see AgUiAgentAdapter
 */
public class AgUiAgent<I, O> extends AbstractAgent<RunAgentInput, Object> {

	private static final String DELEGATE = "delegate";

	private static final ParameterizedTypeReference<RunAgentInput> INPUT_TYPE_REF = new ParameterizedTypeReference<>() {
	};

	private static final ParameterizedTypeReference<Object> OUTPUT_TYPE_REF = new ParameterizedTypeReference<>() {
	};

	private final Agent<I, O> delegate;

	private final HistoryMode historyMode;

	private final boolean systemMessagesAllowed;

	private final BiFunction<RunAgentInput, ExecutionContext, I> inputConverter;

	private final BiFunction<O, ExecutionContext, Object> outputConverter;

	AgUiAgent(AgUiAgentBuilder<I, O> builder) {
		super(builder, INPUT_TYPE_REF, OUTPUT_TYPE_REF);
		this.delegate = builder.delegate;
		this.historyMode = builder.historyMode;
		this.systemMessagesAllowed = builder.systemMessagesAllowed;
		this.inputConverter = builder.inputConverter();
		this.outputConverter = builder.outputConverter();
	}

	/**
	 * Create a builder for an agent exposing the given delegate to AG-UI.
	 * @param delegate the agent to expose
	 * @return the builder
	 */
	public static <I1, O1> AgUiAgentBuilder<I1, O1> builder(Agent<I1, O1> delegate) {
		return new AgUiAgentBuilder<>(delegate);
	}

	@Override
	protected Object execute(RunAgentInput input, ExecutionContext context) {
		if (this.historyMode == HistoryMode.CLIENT) {
			context.getConversation()
				.reset(MessageConverter.toSpringAiMessages(history(input.messages()), this.systemMessagesAllowed));
		}
		I in = this.inputConverter.apply(input, context);
		O output = this.delegate.nestedResult(in, context, DELEGATE).output();
		return this.outputConverter.apply(output, context);
	}

	/**
	 * Return the messages of the request up to and excluding the last one, if it is a
	 * user message, from which the input is derived.
	 */
	private static List<Message> history(List<Message> messages) {
		if (!messages.isEmpty() && messages.get(messages.size() - 1) instanceof UserMessage) {
			return messages.subList(0, messages.size() - 1);
		}
		return messages;
	}

}
