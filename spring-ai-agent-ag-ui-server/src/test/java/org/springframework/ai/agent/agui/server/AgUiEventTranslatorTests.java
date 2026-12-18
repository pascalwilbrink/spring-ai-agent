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
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.agui.community.core.event.Event;
import com.agui.community.core.event.ReasoningEndEvent;
import com.agui.community.core.event.ReasoningMessageContentEvent;
import com.agui.community.core.event.ReasoningMessageEndEvent;
import com.agui.community.core.event.ReasoningMessageStartEvent;
import com.agui.community.core.event.ReasoningStartEvent;
import com.agui.community.core.event.RunErrorEvent;
import com.agui.community.core.event.RunFinishedEvent;
import com.agui.community.core.event.RunStartedEvent;
import com.agui.community.core.event.TextMessageContentEvent;
import com.agui.community.core.event.TextMessageEndEvent;
import com.agui.community.core.event.TextMessageStartEvent;
import com.agui.community.core.message.Role;
import org.junit.jupiter.api.Test;

import org.springframework.ai.agent.AgentEvent;
import org.springframework.ai.agent.AgentRunResult;
import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.RunEvent;
import org.springframework.ai.agent.RunException;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.agent.model.ModelEvent;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.frame.ChatModelFrame;
import org.springframework.ai.chat.prompt.Prompt;

import static org.assertj.core.api.Assertions.assertThat;

class AgUiEventTranslatorTests {

	private static final RunIdentification RUN_ID = new RunIdentification("thread", "run");

	private static final Prompt PROMPT = new Prompt("Hi");

	private final AtomicInteger messageIds = new AtomicInteger();

	private final AgUiEventTranslator translator = new AgUiEventTranslator("thread", "run",
			() -> "m" + this.messageIds.incrementAndGet(), failure -> "failed: " + failure.getMessage());

	@Test
	void streamedTextMessage() {
		List<Event> events = translate(started(), callStarted(""), frame("", new ChatModelFrame.TextDelta("Hello")),
				frame("", new ChatModelFrame.TextDelta(" there")),
				frame("", new ChatModelFrame.TextComplete("Hello there")), callCompleted(""), completed("Hello there"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new TextMessageStartEvent("m1", Role.ASSISTANT), new TextMessageContentEvent("m1", "Hello"),
				new TextMessageContentEvent("m1", " there"), new TextMessageEndEvent("m1"),
				new RunFinishedEvent("thread", "run", null, "Hello there", null, null));
	}

	@Test
	void textMessageWithoutModelStreaming() {
		List<Event> events = translate(started(), callStarted(""), frame("", new ChatModelFrame.TextComplete("Hello")),
				callCompleted(""), completed("Hello"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new TextMessageStartEvent("m1", Role.ASSISTANT), new TextMessageContentEvent("m1", "Hello"),
				new TextMessageEndEvent("m1"), new RunFinishedEvent("thread", "run", null, "Hello", null, null));
	}

	@Test
	void emptyTextIsNotAMessage() {
		List<Event> events = translate(started(), callStarted(""), frame("", new ChatModelFrame.TextComplete("")),
				callCompleted(""), completed(""));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new RunFinishedEvent("thread", "run", null, "", null, null));
	}

	@Test
	void eachModelCallIsAMessage() {
		List<Event> events = translate(started(), callStarted(""), frame("", new ChatModelFrame.TextDelta("One")),
				frame("", new ChatModelFrame.TextComplete("One")), callCompleted(""), callStarted(""),
				frame("", new ChatModelFrame.TextDelta("Two")), frame("", new ChatModelFrame.TextComplete("Two")),
				callCompleted(""), completed("Two"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new TextMessageStartEvent("m1", Role.ASSISTANT), new TextMessageContentEvent("m1", "One"),
				new TextMessageEndEvent("m1"), new TextMessageStartEvent("m2", Role.ASSISTANT),
				new TextMessageContentEvent("m2", "Two"), new TextMessageEndEvent("m2"),
				new RunFinishedEvent("thread", "run", null, "Two", null, null));
	}

	@Test
	void streamedReasoningThenText() {
		List<Event> events = translate(started(), callStarted(""),
				frame("", new ChatModelFrame.ReasoningDelta("Let me", null)),
				frame("", new ChatModelFrame.ReasoningDelta(" think", null)),
				frame("", new ChatModelFrame.TextDelta("Done")), frame("", new ChatModelFrame.TextComplete("Done")),
				frame("", new ChatModelFrame.ReasoningComplete("Let me think", null)), callCompleted(""),
				completed("Done"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"), new ReasoningStartEvent("m1"),
				new ReasoningMessageStartEvent("m1"), new ReasoningMessageContentEvent("m1", "Let me"),
				new ReasoningMessageContentEvent("m1", " think"), new ReasoningMessageEndEvent("m1"),
				new ReasoningEndEvent("m1"), new TextMessageStartEvent("m2", Role.ASSISTANT),
				new TextMessageContentEvent("m2", "Done"), new TextMessageEndEvent("m2"),
				new RunFinishedEvent("thread", "run", null, "Done", null, null));
	}

	@Test
	void reasoningSummaryWithoutModelStreaming() {
		List<Event> events = translate(started(), callStarted(""),
				frame("", new ChatModelFrame.ReasoningComplete(null, "Summary")), callCompleted(""), completed("Done"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"), new ReasoningStartEvent("m1"),
				new ReasoningMessageStartEvent("m1"), new ReasoningMessageContentEvent("m1", "Summary"),
				new ReasoningMessageEndEvent("m1"), new ReasoningEndEvent("m1"),
				new RunFinishedEvent("thread", "run", null, "Done", null, null));
	}

	@Test
	void parallelModelCallsAreSeparateMessages() {
		List<Event> events = translate(started(), callStarted("a/"), callStarted("b/"),
				frame("a/", new ChatModelFrame.TextDelta("A")), frame("b/", new ChatModelFrame.TextDelta("B")),
				frame("b/", new ChatModelFrame.TextComplete("B")), frame("a/", new ChatModelFrame.TextComplete("A")),
				callCompleted("b/"), callCompleted("a/"), completed("AB"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new TextMessageStartEvent("m1", Role.ASSISTANT), new TextMessageContentEvent("m1", "A"),
				new TextMessageStartEvent("m2", Role.ASSISTANT), new TextMessageContentEvent("m2", "B"),
				new TextMessageEndEvent("m2"), new TextMessageEndEvent("m1"),
				new RunFinishedEvent("thread", "run", null, "AB", null, null));
	}

	@Test
	void failedModelCallEndsItsMessages() {
		List<Event> events = translate(started(), callStarted(""), frame("", new ChatModelFrame.TextDelta("Hel")),
				new ModelEvent.ModelCallFailedEvent("", PROMPT, new IllegalStateException("Outage")));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new TextMessageStartEvent("m1", Role.ASSISTANT), new TextMessageContentEvent("m1", "Hel"),
				new TextMessageEndEvent("m1"));
	}

	@Test
	void failedRunEndsOpenMessagesWithAnError() {
		List<Event> events = translate(started(), callStarted(""), frame("", new ChatModelFrame.TextDelta("Hel")),
				new RunEvent.RunFailedEvent("", new RunException(RUN_ID, new IllegalStateException("Boom"))));

		assertThat(events).hasSize(5);
		assertThat(events.subList(0, 4)).containsExactly(new RunStartedEvent("thread", "run"),
				new TextMessageStartEvent("m1", Role.ASSISTANT), new TextMessageContentEvent("m1", "Hel"),
				new TextMessageEndEvent("m1"));
		assertThat(events.get(4)).isInstanceOfSatisfying(RunErrorEvent.class,
				error -> assertThat(error.message()).startsWith("failed: "));
	}

	@Test
	void failureAfterTheEndOfTheRunIsIgnored() {
		List<Event> events = translate(started(),
				new RunEvent.RunFailedEvent("", new RunException(RUN_ID, new IllegalStateException("Boom"))));

		assertThat(events).hasSize(2);
		assertThat(this.translator.fail(new IllegalStateException("Boom"))).isEmpty();
		assertThat(this.translator.complete()).isEmpty();
		assertThat(this.translator.translate(completed("Late"))).isEmpty();
	}

	@Test
	void failureBeforeAnyEventStartsTheRun() {
		assertThat(this.translator.fail(new IllegalArgumentException("Bad input")))
			.containsExactly(new RunStartedEvent("thread", "run"), new RunErrorEvent("failed: Bad input"));
	}

	@Test
	void endWithoutTerminalEventIsAnError() {
		List<Event> events = translate(started());
		events.addAll(this.translator.complete());

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new RunErrorEvent("failed: Run run ended without a result"));
	}

	@Test
	void interruptedRunIsAnError() {
		List<Event> events = translate(started(),
				new RunEvent.RunInterruptedEvent(new InteractionRequiredException("Confirm?", RUN_ID, "")));

		assertThat(events).hasSize(2);
		assertThat(events.get(1)).isInstanceOf(RunErrorEvent.class);
	}

	private List<Event> translate(AgentEvent... events) {
		List<Event> result = new ArrayList<>();
		for (AgentEvent event : events) {
			result.addAll(this.translator.translate(event));
		}
		return result;
	}

	private static AgentEvent started() {
		return new RunEvent.RunStartedEvent("", RUN_ID);
	}

	private static AgentEvent callStarted(String path) {
		return new ModelEvent.ModelCallStartedEvent(path, PROMPT);
	}

	private static AgentEvent callCompleted(String path) {
		return new ModelEvent.ModelCallCompletedEvent(path, PROMPT,
				new ChatResponse(List.of(new Generation(new AssistantMessage("")))));
	}

	private static AgentEvent frame(String path, ChatModelFrame.Content frame) {
		return new ModelEvent.ModelFrameEvent(path, frame);
	}

	private static AgentEvent completed(Object output) {
		return new RunEvent.RunCompletedEvent("", RUN_ID,
				new AgentRunResult<>(RUN_ID, output, List.of(), new EmptyUsage()));
	}

}
