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

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.event.Event;
import io.spring.streamsource.flow.FlowSourceAdapter;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.agent.Agent;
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
 * {@code RUN_ERROR} if the run fails.
 *
 * @author Pascal Wilbrink
 * @see #builder(Agent)
 */
public class AgUiAgentAdapter implements com.agui.community.core.agent.Agent {

	private final Agent<RunAgentInput, ?> delegate;

	private final boolean modelStreaming;

	private final Supplier<String> messageIdGenerator;

	private final Function<Throwable, String> errorMessageConverter;

	private final Function<Exception, String> toolErrorMessageConverter;

	private final @Nullable Executor executor;

	AgUiAgentAdapter(AgUiAgentAdapterBuilder builder) {
		this.delegate = builder.delegate;
		this.modelStreaming = builder.modelStreaming;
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
		RunIdentification runId = new RunIdentification(input.threadId(), input.runId());
		AgUiEventTranslator translator = new AgUiEventTranslator(input.threadId(), input.runId(),
				this.messageIdGenerator, this.errorMessageConverter, this.toolErrorMessageConverter);
		AgUiEventSource source = new AgUiEventSource(() -> this.delegate.run(input, runId, this.modelStreaming),
				translator);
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
