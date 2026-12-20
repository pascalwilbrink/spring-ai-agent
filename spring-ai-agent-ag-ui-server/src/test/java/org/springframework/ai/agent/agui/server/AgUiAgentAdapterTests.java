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
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;

import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.event.Event;
import com.agui.community.core.event.RunErrorEvent;
import com.agui.community.core.event.RunFinishedEvent;
import com.agui.community.core.event.RunStartedEvent;
import com.agui.community.core.event.TextMessageContentEvent;
import com.agui.community.core.event.TextMessageEndEvent;
import com.agui.community.core.event.TextMessageStartEvent;
import com.agui.community.core.message.Role;
import com.agui.community.core.message.UserMessage;
import org.junit.jupiter.api.Test;

import org.springframework.ai.agent.AbstractAgent;
import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.ExecutionContext;
import org.springframework.ai.agent.ExecutionPipeline;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.agent.graph.ModelGraphAgent;
import org.springframework.ai.agent.graph.builtins.ToolCallLoop;
import org.springframework.ai.agent.test.ScriptedChatModel;
import org.springframework.core.ParameterizedTypeReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class AgUiAgentAdapterTests {

	private static final RunAgentInput INPUT = new RunAgentInput("thread", "run", List.of(new UserMessage("1", "Hi")),
			List.of());

	private final ScriptedChatModel chatModel = new ScriptedChatModel();

	private final Agent<RunAgentInput, Object> agent = AgUiAgent
		.builder(ModelGraphAgent.builder(ToolCallLoop.create(), this.chatModel).build())
		.build();

	private final AtomicInteger messageIds = new AtomicInteger();

	@Test
	void streamsTheTextOfTheModel() {
		this.chatModel.reply("Hello there");
		AgUiAgentAdapter adapter = builder(this.agent).build();

		List<Event> events = TestSubscriber.collect(adapter.run(INPUT));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new TextMessageStartEvent("run#m1", Role.ASSISTANT), new TextMessageContentEvent("run#m1", "Hello"),
				new TextMessageContentEvent("run#m1", " there"), new TextMessageEndEvent("run#m1"),
				new RunFinishedEvent("thread", "run", null, "Hello there", null, null));
	}

	@Test
	void sendsTheWholeTextWithoutModelStreaming() {
		this.chatModel.reply("Hello there");
		AgUiAgentAdapter adapter = builder(this.agent).modelStreaming(false).build();

		List<Event> events = TestSubscriber.collect(adapter.run(INPUT));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new TextMessageStartEvent("run#m1", Role.ASSISTANT),
				new TextMessageContentEvent("run#m1", "Hello there"), new TextMessageEndEvent("run#m1"),
				new RunFinishedEvent("thread", "run", null, "Hello there", null, null));
	}

	@Test
	void threadAndRunIdsIdentifyTheRun() {
		AtomicReference<RunIdentification> runId = new AtomicReference<>();
		Agent<RunAgentInput, Object> agent = agent((input, context) -> {
			runId.set(context.getRunId());
			return "Done";
		});

		TestSubscriber.collect(AgUiAgentAdapter.of(agent).run(INPUT));

		assertThat(runId.get()).isEqualTo(new RunIdentification("thread", "run"));
	}

	@Test
	void failedRunEndsWithAGenericError() {
		this.chatModel.failure("Secret details");
		AgUiAgentAdapter adapter = builder(this.agent).build();

		List<Event> events = TestSubscriber.collect(adapter.run(INPUT));

		assertThat(events).first().isEqualTo(new RunStartedEvent("thread", "run"));
		assertThat(events).last().isEqualTo(new RunErrorEvent("The agent run failed"));
		assertThat(events).filteredOn(RunErrorEvent.class::isInstance).hasSize(1);
	}

	@Test
	void errorMessageCanBeCustomized() {
		this.chatModel.failure("Outage");
		AgUiAgentAdapter adapter = builder(this.agent)
			.errorMessageConverter(failure -> "Sorry: " + failure.getClass().getSimpleName())
			.build();

		List<Event> events = TestSubscriber.collect(adapter.run(INPUT));

		assertThat(events).last().isEqualTo(new RunErrorEvent("Sorry: RunException"));
	}

	@Test
	@SuppressWarnings("unchecked")
	void failureToStartTheRunIsAnError() {
		Agent<RunAgentInput, Object> agent = mock(Agent.class);
		given(agent.run(any(), any(), anyBoolean())).willThrow(new IllegalStateException("Boom"));

		List<Event> events = TestSubscriber.collect(AgUiAgentAdapter.of(agent).run(INPUT));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new RunErrorEvent("The agent run failed"));
	}

	@Test
	void runStartsOnSubscription() {
		AtomicInteger runs = new AtomicInteger();
		Agent<RunAgentInput, Object> agent = agent((input, context) -> runs.incrementAndGet());

		Flow.Publisher<Event> publisher = AgUiAgentAdapter.of(agent).run(INPUT);
		assertThat(runs).hasValue(0);

		TestSubscriber.collect(publisher);
		assertThat(runs).hasValue(1);
	}

	@Test
	void eventsAllowASingleSubscriber() {
		Agent<RunAgentInput, Object> agent = agent((input, context) -> "Done");
		Flow.Publisher<Event> publisher = AgUiAgentAdapter.of(agent).run(INPUT);
		TestSubscriber.collect(publisher);

		assertThatIllegalStateException().isThrownBy(() -> TestSubscriber.collect(publisher))
			.havingRootCause()
			.isInstanceOf(IllegalStateException.class)
			.withMessageContaining("single subscriber");
	}

	@Test
	void cancellingTheSubscriptionCancelsTheRun() throws InterruptedException {
		CountDownLatch started = new CountDownLatch(1);
		CountDownLatch interrupted = new CountDownLatch(1);
		Agent<RunAgentInput, Object> agent = agent((input, context) -> {
			started.countDown();
			try {
				Thread.sleep(TimeUnit.MINUTES.toMillis(1));
			}
			catch (InterruptedException ex) {
				interrupted.countDown();
				Thread.currentThread().interrupt();
			}
			return "Done";
		});
		TestSubscriber subscriber = new TestSubscriber();

		AgUiAgentAdapter.of(agent).run(INPUT).subscribe(subscriber);
		assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
		subscriber.cancel();

		assertThat(interrupted.await(10, TimeUnit.SECONDS)).isTrue();
	}

	@Test
	void eventsAreReadWithTheConfiguredExecutor() {
		AtomicInteger executions = new AtomicInteger();
		Executor executor = task -> {
			executions.incrementAndGet();
			new Thread(task).start();
		};
		Agent<RunAgentInput, Object> agent = agent((input, context) -> "Done");

		List<Event> events = TestSubscriber
			.collect(AgUiAgentAdapter.builder(agent).executor(executor).build().run(INPUT));

		assertThat(events).last().isEqualTo(new RunFinishedEvent("thread", "run", null, "Done", null, null));
		assertThat(executions).hasPositiveValue();
	}

	private AgUiAgentAdapterBuilder builder(Agent<RunAgentInput, ?> agent) {
		return AgUiAgentAdapter.builder(agent)
			.steps(false)
			.messageIdGenerator(() -> "m" + this.messageIds.incrementAndGet());
	}

	private static Agent<RunAgentInput, Object> agent(BiFunction<RunAgentInput, ExecutionContext, Object> execution) {
		return new AbstractAgent<>("agent", null, new ParameterizedTypeReference<RunAgentInput>() {
		}, new ParameterizedTypeReference<Object>() {
		}, Map.of(), ExecutionPipeline.builder().build()) {
			@Override
			protected Object execute(RunAgentInput input, ExecutionContext context) {
				return execution.apply(input, context);
			}
		};
	}

}
