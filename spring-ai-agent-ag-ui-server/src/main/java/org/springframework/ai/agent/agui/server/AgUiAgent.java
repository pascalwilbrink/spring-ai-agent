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
import java.util.function.Supplier;

import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.interrupt.Interrupt;
import com.agui.community.core.interrupt.Resume;
import com.agui.community.core.message.Message;
import com.agui.community.core.message.UserMessage;

import org.springframework.ai.agent.AbstractAgent;
import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.ExecutionContext;
import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.ResumeState;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.util.Assert;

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
 * <p>
 * When the delegate asks for input with an {@link InteractionRequiredException}, its
 * payload is converted to an AG-UI {@link Interrupt} with the
 * {@link AgUiAgentBuilder#interruptConverter(BiFunction) interrupt converter}, and the
 * run finishes with an interrupt outcome. A later AG-UI request resumes the run, which
 * requires a {@code CheckpointFeature} enabled on this agent: the {@link Resume} of the
 * request is converted to the resume value of the delegate with the
 * {@link AgUiAgentBuilder#resumeValueConverter(BiFunction) resume value converter}.
 * <p>
 * The tools of the request are frontend tools, offered to the model calls of the
 * delegate, if it runs the model with a
 * {@link org.springframework.ai.agent.ModelExecutionContext ModelExecutionContext}, like
 * a graph agent: calling them interrupts the run, which finishes without outcome, leaving
 * the frontend tool calls of the round of tool calls without result. The client executes
 * them and sends their results as tool messages ending the messages of a new request,
 * which resumes the run, also requiring a {@code CheckpointFeature}: they are the results
 * of the tool calls.
 * <p>
 * The request and the state shared with the client are available as an {@link AgUiRun}
 * attribute. With the {@link HistoryMode#SERVER server history mode}, the conversation is
 * published as a {@code MESSAGES_SNAPSHOT} event when the delegate completes, see
 * {@link AgUiAgentBuilder#messagesSnapshot(boolean)}.
 *
 * @param <I> the input type of the delegate
 * @param <O> the output type of the delegate
 * @author Pascal Wilbrink
 * @see #builder(Agent)
 * @see AgUiAgentAdapter
 */
public class AgUiAgent<I, O> extends AbstractAgent<RunAgentInput, Object> {

	private static final String DELEGATE = "delegate";

	/**
	 * The path of the context of the delegate.
	 */
	static final String DELEGATE_PATH = DELEGATE + "/";

	private static final ParameterizedTypeReference<RunAgentInput> INPUT_TYPE_REF = new ParameterizedTypeReference<>() {
	};

	private static final ParameterizedTypeReference<Object> OUTPUT_TYPE_REF = new ParameterizedTypeReference<>() {
	};

	private final Agent<I, O> delegate;

	private final HistoryMode historyMode;

	private final boolean systemMessagesAllowed;

	private final BiFunction<RunAgentInput, ExecutionContext, I> inputConverter;

	private final BiFunction<O, ExecutionContext, Object> outputConverter;

	private final BiFunction<Object, ExecutionContext, Interrupt> interruptConverter;

	private final BiFunction<Resume, ExecutionContext, Object> resumeValueConverter;

	private final boolean messagesSnapshot;

	AgUiAgent(AgUiAgentBuilder<I, O> builder) {
		super(builder, INPUT_TYPE_REF, OUTPUT_TYPE_REF);
		this.delegate = builder.delegate;
		this.historyMode = builder.historyMode;
		this.systemMessagesAllowed = builder.systemMessagesAllowed;
		this.inputConverter = builder.inputConverter();
		this.outputConverter = builder.outputConverter();
		this.interruptConverter = builder.interruptConverter();
		this.resumeValueConverter = builder.resumeValueConverter();
		this.messagesSnapshot = builder.messagesSnapshot();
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
		context.setAttribute(AgUiRun.KEY, new AgUiRun(context, input));
		context.setAttribute(FrontendTools.KEY, new FrontendTools(context, input.tools()));
		if (this.historyMode == HistoryMode.CLIENT) {
			context.getConversation()
				.reset(MessageConverter.toSpringAiMessages(history(input.messages()), this.systemMessagesAllowed));
		}
		I in = this.inputConverter.apply(input, context);
		return invokeDelegate(() -> this.delegate.nestedResult(in, context, DELEGATE).output(), context);
	}

	@Override
	protected Object resume(ExecutionContext context) {
		context.restoreResumeState(ResumeState.class);
		RunAgentInput input = context.consumeResumeValue(INPUT_TYPE_REF);
		Assert.state(input != null, () -> "Resuming the run at '" + context.getPath() + "' requires an AG-UI request");
		context.setAttribute(AgUiRun.KEY, new AgUiRun(context, input));
		context.setAttribute(FrontendTools.KEY, new FrontendTools(context, input.tools()));
		Object value = resumeValue(input, context);
		return invokeDelegate(() -> this.delegate.resumeNestedResult(context, DELEGATE, value).output(), context);
	}

	/**
	 * Return the resume value of the delegate: the value converted from the single resume
	 * entry of the request, or else the results of the frontend tool calls in its tool
	 * messages.
	 */
	private Object resumeValue(RunAgentInput input, ExecutionContext context) {
		List<Resume> resume = input.resume();
		if (resume != null && !resume.isEmpty()) {
			Assert.state(resume.size() == 1, () -> "Resuming the run at '" + context.getPath() + "' with "
					+ resume.size() + " resume entries, while it has a single interrupt");
			return this.resumeValueConverter.apply(resume.get(0), context);
		}
		FrontendTools.FrontendToolResults results = ToolResultMessages.results(input.messages());
		Assert.state(!results.results().isEmpty(), () -> "Resuming the run at '" + context.getPath()
				+ "' requires an AG-UI request with resume entries or the results of its frontend tool calls");
		return results;
	}

	private Object invokeDelegate(Supplier<O> invocation, ExecutionContext context) {
		O output;
		try {
			output = invocation.get();
		}
		catch (InteractionRequiredException ex) {
			if (ex.getPayload() instanceof FrontendToolCalls) {
				throw ex;
			}
			Interrupt interrupt = Interrupts.withId(this.interruptConverter.apply(ex.getPayload(), context),
					Interrupts.id(ex.getRunId()));
			InteractionRequiredException converted = new InteractionRequiredException(interrupt, ex.getRunId(),
					ex.getPath());
			converted.initCause(ex);
			throw converted;
		}
		if (this.messagesSnapshot) {
			context.getPipeline()
				.publish(new AgUiRunEvent.MessagesSnapshot(context.getPath(), context.getConversation().getMessages()));
		}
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
