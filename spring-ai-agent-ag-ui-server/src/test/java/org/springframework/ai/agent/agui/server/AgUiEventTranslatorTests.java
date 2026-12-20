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
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.agui.community.core.event.CustomEvent;
import com.agui.community.core.event.Event;
import com.agui.community.core.event.JsonPatchOperation;
import com.agui.community.core.event.ReasoningEndEvent;
import com.agui.community.core.event.ReasoningMessageContentEvent;
import com.agui.community.core.event.ReasoningMessageEndEvent;
import com.agui.community.core.event.ReasoningMessageStartEvent;
import com.agui.community.core.event.ReasoningStartEvent;
import com.agui.community.core.event.RunErrorEvent;
import com.agui.community.core.event.RunFinishedEvent;
import com.agui.community.core.event.RunStartedEvent;
import com.agui.community.core.event.StateDeltaEvent;
import com.agui.community.core.event.StateSnapshotEvent;
import com.agui.community.core.event.StepFinishedEvent;
import com.agui.community.core.event.StepStartedEvent;
import com.agui.community.core.event.TextMessageContentEvent;
import com.agui.community.core.event.TextMessageEndEvent;
import com.agui.community.core.event.TextMessageStartEvent;
import com.agui.community.core.event.ToolCallArgsEvent;
import com.agui.community.core.event.ToolCallEndEvent;
import com.agui.community.core.event.ToolCallResultEvent;
import com.agui.community.core.event.ToolCallStartEvent;
import com.agui.community.core.interrupt.Interrupt;
import com.agui.community.core.interrupt.InterruptOutcome;
import com.agui.community.core.message.FunctionCall;
import com.agui.community.core.message.Role;
import com.agui.community.core.message.ToolCall;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.ai.agent.AgentEvent;
import org.springframework.ai.agent.AgentLifecycleEvent;
import org.springframework.ai.agent.AgentRunResult;
import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.RunEvent;
import org.springframework.ai.agent.RunException;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.agent.graph.NodeEvent;
import org.springframework.ai.agent.model.ModelEvent;
import org.springframework.ai.agent.tools.ToolEvent;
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

	private static final String PARIS = "{\"city\":\"Paris\"}";

	private static final String LYON = "{\"city\":\"Lyon\"}";

	private final AtomicInteger messageIds = new AtomicInteger();

	private final AgUiEventTranslator translator = new AgUiEventTranslator("thread", "run",
			() -> "m" + this.messageIds.incrementAndGet(), failure -> "failed: " + failure.getMessage(),
			failure -> "tool failed: " + failure.getMessage());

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
	void stepsAreNamedAfterTheirPathRelativeToTheRootPath() {
		this.translator.steps("delegate/");
		List<Event> events = translate(started(), new AgentLifecycleEvent.AgentStartedEvent("", "in"),
				new AgentLifecycleEvent.AgentStartedEvent("delegate/", "in"),
				new NodeEvent.NodeStartedEvent("delegate/", "plan", "in"),
				new NodeEvent.NodeCompletedEvent("delegate/", "plan", "out"),
				new AgentLifecycleEvent.AgentStartedEvent("delegate/research/", "in"),
				new NodeEvent.NodeStartedEvent("delegate/research/", "search", "in"),
				new NodeEvent.NodeFailedEvent("delegate/research/", "search", "in", new IllegalStateException()),
				new AgentLifecycleEvent.AgentCompletedEvent("delegate/research/", "out"), completed("Done"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"), new StepStartedEvent("plan"),
				new StepFinishedEvent("plan"), new StepStartedEvent("research"),
				new StepStartedEvent("research/search"), new StepFinishedEvent("research/search"),
				new StepFinishedEvent("research"), new RunFinishedEvent("thread", "run", null, "Done", null, null));
	}

	@Test
	void openStepsAreFinishedWhenTheRunEnds() {
		this.translator.steps("");
		List<Event> events = translate(started(), new NodeEvent.NodeStartedEvent("", "outer", "in"),
				new NodeEvent.NodeStartedEvent("sub/", "inner", "in"), interrupted("Sure?"));

		assertThat(events).hasSize(6);
		assertThat(events.subList(3, 5)).containsExactly(new StepFinishedEvent("sub/inner"),
				new StepFinishedEvent("outer"));
	}

	@Test
	void stepsAreNotPublishedByDefault() {
		List<Event> events = translate(started(), new NodeEvent.NodeStartedEvent("", "plan", "in"),
				new NodeEvent.NodeCompletedEvent("", "plan", "out"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"));
	}

	@Test
	void stateChangesAreDeltasFromTheStateOfTheRequest() {
		this.translator.state(Map.of("city", "Paris"));
		List<Event> events = translate(started(), stateChanged("{\"city\":\"Lyon\"}"),
				stateChanged("{\"city\":\"Lyon\"}"), stateChanged("{\"city\":\"Lyon\",\"days\":2}"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new StateDeltaEvent(List.of(new JsonPatchOperation("replace", "/city", "Lyon"))),
				new StateDeltaEvent(List.of(new JsonPatchOperation("add", "/days", 2))));
	}

	@Test
	void firstStateChangeWithoutStateInTheRequestIsASnapshot() {
		List<Event> events = translate(started(), stateChanged("{\"city\":\"Lyon\"}"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new StateSnapshotEvent(Map.of("city", "Lyon")));
	}

	@Test
	void customEvent() {
		List<Event> events = translate(started(), new AgUiRunEvent.Custom("", "progress", 50));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"), new CustomEvent("progress", 50));
	}

	@Test
	void interruptedRunFinishesWithAnInterruptOutcome() {
		Interrupt interrupt = new Interrupt("run#1", "input_required", "Confirm?");
		List<Event> events = translate(started(), interrupted(interrupt));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new RunFinishedEvent("thread", "run", new InterruptOutcome(List.of(interrupt)), null, null, null));
	}

	@Test
	void interruptedRunWithAnotherPayloadHasADefaultInterrupt() {
		List<Event> events = translate(started(), interrupted("Confirm?"));

		Interrupt interrupt = ((InterruptOutcome) ((RunFinishedEvent) events.get(1)).outcome()).interrupts().get(0);
		assertThat(interrupt.id()).startsWith("run#");
		assertThat(Interrupts.runId(interrupt.id())).isEqualTo("run");
		assertThat(interrupt.reason()).isEqualTo("input_required");
		assertThat(interrupt.message()).isEqualTo("Confirm?");
	}

	@Test
	void toolCallInterruptingTheRunHasNoResultAndIsTheToolCallOfTheInterrupt() {
		Interrupt interrupt = new Interrupt("run#1", "input_required", "Sure?");
		List<Event> events = translate(started(), callStarted(""), toolCallFrame("", "call-1", "book", PARIS),
				callCompleted(""), toolStarted("", "book", PARIS),
				toolFailed("", "book", PARIS, new InteractionRequiredException(interrupt, RUN_ID, "book")),
				interrupted(interrupt));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new ToolCallStartEvent("call-1", "book", "m1", null, null), new ToolCallArgsEvent("call-1", PARIS),
				new ToolCallEndEvent("call-1"),
				new RunFinishedEvent("thread", "run",
						new InterruptOutcome(List.of(Interrupts.withToolCallId(interrupt, "call-1"))), null, null,
						null));
	}

	@Test
	void runWaitingForFrontendToolCallsFinishesWithoutOutcomeAndMessagesIdentifyTheRun() {
		this.translator.runIdOfMessages("first");
		FrontendToolCalls toolCalls = new FrontendToolCalls(List.of(new FrontendToolCall("call-1", "confirm", PARIS)));
		List<Event> events = translate(started(), callStarted(""), toolCallFrame("", "call-1", "confirm", PARIS),
				callCompleted(""), toolStarted("", "confirm", PARIS),
				toolFailed("", "confirm", PARIS, new InteractionRequiredException(toolCalls, RUN_ID, "confirm")),
				interrupted(toolCalls));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new ToolCallStartEvent("call-1", "confirm", "first#m1", null, null),
				new ToolCallArgsEvent("call-1", PARIS), new ToolCallEndEvent("call-1"),
				new RunFinishedEvent("thread", "run", null, null, null, null));
	}

	@Test
	void toolCallsSentByTheClientKeepTheirIdAndFrontendToolResultsAreNotPublished() {
		AgUiEventTranslator translator = new AgUiEventTranslator("thread", "run",
				() -> "m" + this.messageIds.incrementAndGet(), error -> "Failed", error -> "Tool failed",
				Set.of("confirm"));
		translator.requestedToolCalls(List.of(new ToolCall("call-1", new FunctionCall("weather", PARIS)),
				new ToolCall("call-2", new FunctionCall("confirm", LYON))));
		List<Event> events = new ArrayList<>();
		for (AgentEvent event : List.of(started(), toolStarted("", "weather", PARIS),
				toolCompleted("", "weather", PARIS, "Sunny"), toolStarted("", "confirm", LYON),
				toolCompleted("", "confirm", LYON, "yes"), completed("Done"))) {
			events.addAll(translator.translate(event));
		}

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new ToolCallResultEvent("m1", "call-1", "Sunny", Role.TOOL, null, null),
				new RunFinishedEvent("thread", "run", null, "Done", null, null));
	}

	@Test
	void toolCallOfAModelCallAndItsResult() {
		List<Event> events = translate(started(), callStarted(""),
				frame("", new ChatModelFrame.TextComplete("Checking")), toolCallFrame("", "call-1", "weather", PARIS),
				callCompleted(""), toolStarted("", "weather", PARIS), toolCompleted("", "weather", PARIS, "Sunny"),
				completed("Sunny"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new TextMessageStartEvent("m1", Role.ASSISTANT), new TextMessageContentEvent("m1", "Checking"),
				new TextMessageEndEvent("m1"), new ToolCallStartEvent("call-1", "weather", "m1", null, null),
				new ToolCallArgsEvent("call-1", PARIS), new ToolCallEndEvent("call-1"),
				new ToolCallResultEvent("m2", "call-1", "Sunny", Role.TOOL, null, null),
				new RunFinishedEvent("thread", "run", null, "Sunny", null, null));
	}

	@Test
	void toolCallsOfAModelCallWithoutTextShareTheirAssistantMessage() {
		List<Event> events = translate(started(), callStarted(""), toolCallFrame("", "call-1", "weather", PARIS),
				toolCallFrame("", "call-2", "weather", LYON), callCompleted(""));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new ToolCallStartEvent("call-1", "weather", "m1", null, null), new ToolCallArgsEvent("call-1", PARIS),
				new ToolCallEndEvent("call-1"), new ToolCallStartEvent("call-2", "weather", "m1", null, null),
				new ToolCallArgsEvent("call-2", LYON), new ToolCallEndEvent("call-2"));
	}

	@Test
	void identicalToolCallsAreMatchedInOrder() {
		List<Event> events = translate(started(), callStarted(""), toolCallFrame("", "call-1", "weather", PARIS),
				toolCallFrame("", "call-2", "weather", PARIS), callCompleted(""), toolStarted("", "weather", PARIS),
				toolCompleted("", "weather", PARIS, "Sunny"), toolStarted("", "weather", PARIS),
				toolCompleted("", "weather", PARIS, "Still sunny"));

		assertThat(events).filteredOn(ToolCallResultEvent.class::isInstance)
			.containsExactly(new ToolCallResultEvent("m2", "call-1", "Sunny", Role.TOOL, null, null),
					new ToolCallResultEvent("m3", "call-2", "Still sunny", Role.TOOL, null, null));
	}

	@Test
	void toolCallsAreMatchedByNameAndArguments() {
		List<Event> events = translate(started(), callStarted(""), toolCallFrame("", "call-1", "weather", PARIS),
				toolCallFrame("", "call-2", "weather", LYON), callCompleted(""), toolStarted("", "weather", LYON),
				toolCompleted("", "weather", LYON, "Rainy"), toolStarted("", "weather", PARIS),
				toolCompleted("", "weather", PARIS, "Sunny"));

		assertThat(events).filteredOn(ToolCallResultEvent.class::isInstance)
			.containsExactly(new ToolCallResultEvent("m2", "call-2", "Rainy", Role.TOOL, null, null),
					new ToolCallResultEvent("m3", "call-1", "Sunny", Role.TOOL, null, null));
	}

	@Test
	void toolCallsOfTheSamePathArePreferred() {
		List<Event> events = translate(started(), callStarted("a/"), toolCallFrame("a/", "call-a", "weather", PARIS),
				callCompleted("a/"), callStarted("b/"), toolCallFrame("b/", "call-b", "weather", PARIS),
				callCompleted("b/"), toolStarted("b/", "weather", PARIS), toolCompleted("b/", "weather", PARIS, "B"),
				toolStarted("x/", "weather", PARIS), toolCompleted("x/", "weather", PARIS, "A"));

		assertThat(events).filteredOn(ToolCallResultEvent.class::isInstance)
			.containsExactly(new ToolCallResultEvent("m3", "call-b", "B", Role.TOOL, null, null),
					new ToolCallResultEvent("m4", "call-a", "A", Role.TOOL, null, null));
	}

	@Test
	void failedToolCallHasAnErrorResult() {
		List<Event> events = translate(started(), callStarted(""), toolCallFrame("", "call-1", "weather", PARIS),
				callCompleted(""), toolStarted("", "weather", PARIS),
				new ToolEvent.ToolCallFailedEvent("", "weather", PARIS, new IllegalStateException("Timeout")));

		assertThat(events).last()
			.isEqualTo(new ToolCallResultEvent("m2", "call-1", "tool failed: Timeout", Role.TOOL, null, null));
	}

	@Test
	void toolCallNotRequestedByAModelCallIsPublishedWhenItStarts() {
		List<Event> events = translate(started(), toolStarted("", "weather", PARIS),
				toolCompleted("", "weather", PARIS, "Sunny"));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new ToolCallStartEvent("m1", "weather", null, null, null), new ToolCallArgsEvent("m1", PARIS),
				new ToolCallEndEvent("m1"), new ToolCallResultEvent("m2", "m1", "Sunny", Role.TOOL, null, null));
	}

	@Test
	void toolCallWithoutIdOrArgumentsGetsAnId() {
		List<Event> events = translate(started(), callStarted(""), toolCallFrame("", "", "now", ""));

		assertThat(events).containsExactly(new RunStartedEvent("thread", "run"),
				new ToolCallStartEvent("m1", "now", "m2", null, null), new ToolCallEndEvent("m1"));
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

	private static AgentEvent toolCallFrame(String path, String id, String name, String arguments) {
		return frame(path,
				new ChatModelFrame.ToolCallComplete(new AssistantMessage.ToolCall(id, "function", name, arguments)));
	}

	private static AgentEvent toolStarted(String path, String name, String arguments) {
		return new ToolEvent.ToolCallStartedEvent(path, name, arguments);
	}

	private static AgentEvent toolCompleted(String path, String name, String arguments, String result) {
		return new ToolEvent.ToolCallCompletedEvent(path, name, arguments, result);
	}

	private static AgentEvent toolFailed(String path, String name, String arguments, RuntimeException error) {
		return new ToolEvent.ToolCallFailedEvent(path, name, arguments, error);
	}

	private static AgentEvent stateChanged(String json) {
		return new AgUiRunEvent.StateChanged("", JsonMapper.shared().readTree(json));
	}

	private static AgentEvent interrupted(Object payload) {
		return new RunEvent.RunInterruptedEvent("", RUN_ID, payload);
	}

	private static AgentEvent completed(Object output) {
		return new RunEvent.RunCompletedEvent("", RUN_ID,
				new AgentRunResult<>(RUN_ID, output, List.of(), new EmptyUsage()));
	}

}
