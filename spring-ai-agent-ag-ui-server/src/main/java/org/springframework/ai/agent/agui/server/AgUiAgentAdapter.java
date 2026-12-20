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

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.event.Event;
import com.agui.community.core.interrupt.Resume;
import com.agui.community.core.message.AssistantMessage;
import com.agui.community.core.message.Message;
import com.agui.community.core.message.ToolCall;
import com.agui.community.core.tool.Tool;
import io.spring.streamsource.flow.FlowSourceAdapter;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.AgentRun;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.util.Assert;

/**
 * An AG-UI {@link com.agui.community.core.agent.Agent} running a Spring AI {@link Agent}
 * taking the {@link RunAgentInput} of the AG-UI request, typically an {@link AgUiAgent},
 * and publishing the events of its run as AG-UI events.
 * <p>
 * The AG-UI {@code threadId} is the sessionId of the run, and the AG-UI {@code runId} is
 * its runId. Each call to {@link #run(RunAgentInput)} returns a publisher allowing a
 * single subscriber, which starts the run, with model streaming by default, and reads its
 * events on a virtual thread on Java 21+, or else on a platform thread, unless
 * {@link AgUiAgentAdapterBuilder#executor(Executor) an executor} is configured.
 * Cancelling the subscription cancels the run.
 * <p>
 * The events form a well-formed AG-UI stream: {@code RUN_STARTED}, the text and reasoning
 * messages of the model calls, the tool calls they request and the results of their
 * execution, then {@code RUN_FINISHED} with the output of the agent as result, or
 * {@code RUN_ERROR} if the run fails. The nodes of graphs and the subagents are steps,
 * unless {@link AgUiAgentAdapterBuilder#steps(boolean) disabled}, and the events
 * published with an {@link AgUiRun}, like state changes, are published too. An
 * interrupted run finishes with an interrupt outcome, see {@link AgUiAgent}.
 * <p>
 * A request with {@code resume} entries, answering the interrupts of an earlier run,
 * resumes that run, identified by the ids of the interrupts, with the request as resume
 * value. So does a request whose messages end with the results of the frontend tool calls
 * of an earlier run, as tool messages following the assistant message calling the tools,
 * whose id identifies the run. The agent must be resumable, typically with a
 * {@code CheckpointFeature}.
 *
 * @author Pascal Wilbrink
 * @see #builder(Agent)
 */
public class AgUiAgentAdapter implements com.agui.community.core.agent.Agent {

	private final Agent<RunAgentInput, ?> delegate;

	private final boolean modelStreaming;

	private final boolean steps;

	private final Supplier<String> messageIdGenerator;

	private final Function<Throwable, String> errorMessageConverter;

	private final Function<Exception, String> toolErrorMessageConverter;

	private final @Nullable Executor executor;

	AgUiAgentAdapter(AgUiAgentAdapterBuilder builder) {
		this.delegate = builder.delegate;
		this.modelStreaming = builder.modelStreaming;
		this.steps = builder.steps;
		this.messageIdGenerator = builder.messageIdGenerator;
		this.errorMessageConverter = builder.errorMessageConverter;
		this.toolErrorMessageConverter = builder.toolErrorMessageConverter;
		this.executor = builder.executor;
	}

	/**
	 * Create a builder of adapters running the given agent.
	 * @param delegate the agent taking the AG-UI request, typically an {@link AgUiAgent}
	 * @return the builder
	 */
	public static AgUiAgentAdapterBuilder builder(Agent<RunAgentInput, ?> delegate) {
		return new AgUiAgentAdapterBuilder(delegate);
	}

	/**
	 * Create an adapter running the given agent with the default settings.
	 * @param delegate the agent taking the AG-UI request, typically an {@link AgUiAgent}
	 * @return the adapter
	 */
	public static AgUiAgentAdapter of(Agent<RunAgentInput, ?> delegate) {
		return builder(delegate).build();
	}

	@Override
	public Flow.Publisher<Event> run(RunAgentInput input) {
		Assert.notNull(input, "input must not be null");
		AgUiEventTranslator translator = new AgUiEventTranslator(input.threadId(), input.runId(),
				this.messageIdGenerator, this.errorMessageConverter, this.toolErrorMessageConverter,
				toolNames(input.tools()));
		translator.state(input.state());
		if (this.steps) {
			translator.steps((this.delegate instanceof AgUiAgent<?, ?>) ? AgUiAgent.DELEGATE_PATH : "");
		}
		Supplier<AgentRun<?>> runStarter = () -> {
			String interruptedRunId = interruptedRunId(input);
			translator.runIdOfMessages((interruptedRunId != null) ? interruptedRunId : input.runId());
			if (interruptedRunId == null) {
				return this.delegate.run(input, new RunIdentification(input.threadId(), input.runId()),
						this.modelStreaming);
			}
			translator.requestedToolCalls(lastToolCalls(input.messages()));
			return this.delegate.resumeRun(new RunIdentification(input.threadId(), interruptedRunId), input,
					this.modelStreaming);
		};
		AgUiEventSource source = new AgUiEventSource(runStarter, translator);
		if (this.executor != null) {
			return FlowSourceAdapter.toPublisher(source, this.executor);
		}
		try {
			return FlowSourceAdapter.toPublisher(source);
		}
		catch (IllegalStateException ex) {
			// No virtual threads before Java 21
			return FlowSourceAdapter.toPublisher(source, PlatformThreads.EXECUTOR);
		}
	}

	/**
	 * Return the id of the run the given request resumes, if any: the run interrupted by
	 * the interrupts its resume entries answer, or else the run whose frontend tool calls
	 * the tool messages ending its messages answer.
	 */
	private static @Nullable String interruptedRunId(RunAgentInput input) {
		List<Resume> resume = input.resume();
		if (resume == null || resume.isEmpty()) {
			return ToolResultMessages.answeredRunId(input.messages());
		}
		String runId = null;
		for (Resume entry : resume) {
			String interruptedRunId = Interrupts.runId(entry.interruptId());
			if (interruptedRunId == null) {
				throw new IllegalArgumentException(
						"AG-UI run " + input.runId() + " resumes unknown interrupt " + entry.interruptId());
			}
			if (runId != null && !runId.equals(interruptedRunId)) {
				throw new IllegalArgumentException(
						"AG-UI run " + input.runId() + " resumes the interrupts of several runs");
			}
			runId = interruptedRunId;
		}
		Assert.state(runId != null, "No resume entry");
		return runId;
	}

	private static Set<String> toolNames(@Nullable List<Tool> tools) {
		Set<String> names = new HashSet<>();
		if (tools != null) {
			tools.forEach(tool -> names.add(tool.name()));
		}
		return names;
	}

	/**
	 * Return the tool calls of the last assistant message, if any.
	 */
	private static List<ToolCall> lastToolCalls(@Nullable List<Message> messages) {
		if (messages != null) {
			for (int i = messages.size() - 1; i >= 0; i--) {
				if (messages.get(i) instanceof AssistantMessage assistantMessage) {
					return (assistantMessage.toolCalls() != null) ? assistantMessage.toolCalls() : List.of();
				}
			}
		}
		return List.of();
	}

	/**
	 * Cached daemon platform threads, reading the events of runs before Java 21.
	 */
	private static final class PlatformThreads {

		private static final AtomicInteger COUNTER = new AtomicInteger();

		static final ExecutorService EXECUTOR = Executors.newCachedThreadPool(runnable -> {
			Thread thread = new Thread(runnable, "ag-ui-run-" + COUNTER.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		});

	}

}
