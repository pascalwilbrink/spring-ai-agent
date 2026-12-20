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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.event.Event;
import com.agui.community.core.event.EventType;
import com.agui.community.core.event.RunErrorEvent;
import com.agui.community.core.event.RunFinishedEvent;
import com.agui.community.core.event.ToolCallArgsEvent;
import com.agui.community.core.event.ToolCallStartEvent;
import com.agui.community.core.interrupt.Interrupt;
import com.agui.community.core.interrupt.InterruptOutcome;
import com.agui.community.core.interrupt.Resume;
import com.agui.community.core.interrupt.ResumeStatus;
import com.agui.community.core.message.FunctionCall;
import com.agui.community.core.message.Message;
import com.agui.community.core.message.ToolCall;
import com.agui.community.core.message.ToolMessage;
import com.agui.community.core.message.UserMessage;
import com.agui.community.core.tool.Tool;
import com.agui.community.core.tool.ToolParameters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.checkpoint.CheckpointFeature;
import org.springframework.ai.agent.checkpoint.CheckpointStore;
import org.springframework.ai.agent.checkpoint.InMemoryCheckpointStore;
import org.springframework.ai.agent.graph.ModelGraphAgent;
import org.springframework.ai.agent.graph.builtins.AgentNodes;
import org.springframework.ai.agent.graph.builtins.ToolCallLoop;
import org.springframework.ai.agent.test.ScriptedChatModel;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.graph.Graph;
import org.springframework.ai.graph.Node;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.annotation.ToolParam;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Interrupts of AG-UI runs, resumed by later AG-UI requests, including the ones of
 * frontend tools.
 *
 * @author Pascal Wilbrink
 */
class AgUiInterruptTests {

	private static final List<Message> MESSAGES = List.of(new UserMessage("1", "spring"));

	private static final String CONFIRM_ARGUMENTS = "{\"question\":\"Book the flight?\"}";

	private static final Tool CONFIRM_TOOL = new Tool("confirm", "Ask the user to confirm",
			new ToolParameters(Map.of("question", Map.of("type", "string")), List.of("question")));

	private final CheckpointStore checkpointStore = new InMemoryCheckpointStore();

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void interruptFinishesTheRunAndAResumeRequestResumesIt(boolean modelStreaming) {
		ScriptedChatModel chatModel = new ScriptedChatModel().reply("Petals wake, spring is here");
		Agent<RunAgentInput, Object> agent = AgUiAgent.builder(publisher(chatModel))
			.resumeValueConverter(
					(resume, context) -> JsonMapper.shared().convertValue(resume.payload(), Approval.class))
			.enable(new CheckpointFeature(this.checkpointStore))
			.build();
		AgUiAgentAdapter adapter = AgUiAgentAdapter.builder(agent).modelStreaming(modelStreaming).build();

		List<Event> events = TestSubscriber.collect(adapter.run(input("run-1", MESSAGES, List.of(), List.of())));

		Interrupt interrupt = interrupt(events);
		assertThat(interrupt.reason()).isEqualTo("input_required");
		assertThat(interrupt.message()).isEqualTo("Publish 'Petals wake, spring is here'?");
		assertThat(interrupt.toolCallId()).isNull();
		assertThat(interrupt.id()).startsWith("run-1#");
		assertThat(events).filteredOn(event -> event.type() == EventType.TEXT_MESSAGE_START).hasSize(1);

		Resume resume = new Resume(interrupt.id(), ResumeStatus.RESOLVED,
				Map.of("approved", true, "comment", "Lovely"));
		List<Event> resumed = TestSubscriber.collect(adapter.run(input("run-2", MESSAGES, List.of(), List.of(resume))));

		assertThat(resumed).first().extracting(Event::type).isEqualTo(EventType.RUN_STARTED);
		assertThat(resumed).last()
			.isEqualTo(new RunFinishedEvent("thread", "run-2", null, new Approval(true, "Lovely"), null, null));
		// The draft was not written again
		assertThat(chatModel.getPrompts()).hasSize(1);
	}

	@Test
	void cancelledInterruptResumesWithADefaultValue() {
		Node<String, String> confirm = AgentNodes.interrupt("confirm", String.class, String.class, text -> "Sure?");
		Graph<String, String> graph = Graph.sequence()
			.inputType(String.class)
			.then(AgentNodes.callModel("draft"))
			.transform(AssistantMessage::getText)
			.then(confirm)
			.build();
		Agent<RunAgentInput, Object> agent = AgUiAgent
			.builder(ModelGraphAgent.builder(graph, new ScriptedChatModel().reply("Draft")).build())
			.enable(new CheckpointFeature(this.checkpointStore))
			.build();
		AgUiAgentAdapter adapter = AgUiAgentAdapter.of(agent);

		Interrupt interrupt = interrupt(
				TestSubscriber.collect(adapter.run(input("run-1", MESSAGES, List.of(), List.of()))));
		Resume resume = new Resume(interrupt.id(), ResumeStatus.CANCELLED, null);
		List<Event> resumed = TestSubscriber.collect(adapter.run(input("run-2", MESSAGES, List.of(), List.of(resume))));

		assertThat(resumed).last()
			.isEqualTo(new RunFinishedEvent("thread", "run-2", null, AgUiAgentBuilder.CANCELLED, null, null));
	}

	@Test
	void customInterruptConverter() {
		Node<String, String> confirm = AgentNodes.interrupt("confirm", String.class, String.class, text -> "Sure?");
		Graph<String, String> graph = Graph.sequence().inputType(String.class).then(confirm).build();
		Agent<RunAgentInput, Object> agent = AgUiAgent
			.builder(ModelGraphAgent.builder(graph, new ScriptedChatModel()).build())
			.interruptConverter((payload, context) -> new Interrupt("ignored", "confirmation", payload + " Really?"))
			.enable(new CheckpointFeature(this.checkpointStore))
			.build();

		Interrupt interrupt = interrupt(
				TestSubscriber.collect(AgUiAgentAdapter.of(agent).run(input("run-1", MESSAGES, List.of(), List.of()))));

		assertThat(interrupt.id()).startsWith("run-1#");
		assertThat(interrupt.reason()).isEqualTo("confirmation");
		assertThat(interrupt.message()).isEqualTo("Sure? Really?");
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void frontendToolCallFinishesTheRunAndItsResultResumesIt(boolean modelStreaming) {
		ScriptedChatModel chatModel = new ScriptedChatModel().replyWithToolCall("confirm", CONFIRM_ARGUMENTS)
			.reply("Flight booked");
		AgUiAgentAdapter adapter = AgUiAgentAdapter.builder(assistant(chatModel))
			.modelStreaming(modelStreaming)
			.build();

		List<Event> events = TestSubscriber
			.collect(adapter.run(input("run-1", MESSAGES, List.of(CONFIRM_TOOL), List.of())));

		// The model is offered the frontend tool
		assertThat(((ToolCallingChatOptions) chatModel.getPrompts().get(0).getOptions()).getToolCallbacks())
			.anySatisfy(callback -> {
				assertThat(callback.getToolDefinition().name()).isEqualTo("confirm");
				assertThat(callback.getToolDefinition().inputSchema()).contains("\"question\"");
			});
		assertThat(events).noneMatch(event -> event.type() == EventType.TOOL_CALL_RESULT);
		com.agui.community.core.message.AssistantMessage toolCalls = pendingToolCalls(events, "run-1");
		assertThat(toolCalls.id()).startsWith("run-1#");
		assertThat(toolCalls.toolCalls())
			.containsExactly(new ToolCall("call-1", new FunctionCall("confirm", CONFIRM_ARGUMENTS)));

		List<Message> messages = List.of(MESSAGES.get(0), toolCalls,
				new ToolMessage("3", "{\"confirmed\":true}", "call-1"));
		List<Event> resumed = TestSubscriber
			.collect(adapter.run(input("run-2", messages, List.of(CONFIRM_TOOL), List.of())));

		// The client already has the frontend tool call and its result
		assertThat(resumed).noneMatch(
				event -> event.type() == EventType.TOOL_CALL_START || event.type() == EventType.TOOL_CALL_RESULT);
		assertThat(resumed).last()
			.isEqualTo(new RunFinishedEvent("thread", "run-2", null, "Flight booked", null, null));
		assertThat(chatModel.getPrompts()).hasSize(2);
		assertThat(chatModel.lastPrompt().getInstructions()).filteredOn(ToolResponseMessage.class::isInstance)
			.singleElement()
			.isInstanceOfSatisfying(ToolResponseMessage.class,
					response -> assertThat(response.getResponses().get(0).responseData())
						.isEqualTo("{\"confirmed\":true}"));
	}

	@Test
	void frontendToolCallsOfARoundAreResumedTogether() {
		AssistantMessage reply = twoConfirmCalls();
		ScriptedChatModel chatModel = new ScriptedChatModel().reply(reply).reply("Both answered");
		AgUiAgentAdapter adapter = AgUiAgentAdapter.of(assistant(chatModel));

		com.agui.community.core.message.AssistantMessage toolCalls = pendingToolCalls(
				TestSubscriber.collect(adapter.run(input("run-1", MESSAGES, List.of(CONFIRM_TOOL), List.of()))),
				"run-1");

		assertThat(toolCalls.toolCalls()).extracting(ToolCall::id).containsExactly("call-a", "call-b");
		List<Message> messages = List.of(MESSAGES.get(0), toolCalls, new ToolMessage("3", "yes B", "call-b"),
				new ToolMessage("4", "yes A", "call-a"));
		List<Event> resumed = TestSubscriber
			.collect(adapter.run(input("run-2", messages, List.of(CONFIRM_TOOL), List.of())));

		assertThat(resumed).last()
			.isEqualTo(new RunFinishedEvent("thread", "run-2", null, "Both answered", null, null));
		assertThat(chatModel.lastPrompt().getInstructions()).filteredOn(ToolResponseMessage.class::isInstance)
			.singleElement()
			.isInstanceOfSatisfying(ToolResponseMessage.class,
					response -> assertThat(response.getResponses())
						.extracting(ToolResponseMessage.ToolResponse::responseData)
						.containsExactly("yes A", "yes B"));
	}

	@Test
	void frontendToolCallsAnsweredPartiallyFinishTheRunAgain() {
		AssistantMessage reply = twoConfirmCalls();
		ScriptedChatModel chatModel = new ScriptedChatModel().reply(reply).reply("Both answered");
		AgUiAgentAdapter adapter = AgUiAgentAdapter.of(assistant(chatModel));

		com.agui.community.core.message.AssistantMessage toolCalls = pendingToolCalls(
				TestSubscriber.collect(adapter.run(input("run-1", MESSAGES, List.of(CONFIRM_TOOL), List.of()))),
				"run-1");
		List<Event> partial = TestSubscriber.collect(
				adapter.run(input("run-2", List.of(MESSAGES.get(0), toolCalls, new ToolMessage("3", "yes A", "call-a")),
						List.of(CONFIRM_TOOL), List.of())));

		assertThat(partial).noneMatch(event -> event.type() == EventType.TOOL_CALL_START);
		assertThat(partial).last().isEqualTo(new RunFinishedEvent("thread", "run-2", null, null, null, null));
		List<Event> resumed = TestSubscriber.collect(
				adapter.run(input("run-3", List.of(MESSAGES.get(0), toolCalls, new ToolMessage("3", "yes A", "call-a"),
						new ToolMessage("4", "yes B", "call-b")), List.of(CONFIRM_TOOL), List.of())));

		assertThat(resumed).last()
			.isEqualTo(new RunFinishedEvent("thread", "run-3", null, "Both answered", null, null));
	}

	@Test
	void frontendToolCallsOfAResumedRunAreResumedAsTheOnesOfTheInterruptedRun() {
		ScriptedChatModel chatModel = new ScriptedChatModel().replyWithToolCall("confirm", CONFIRM_ARGUMENTS)
			.replyWithToolCall("confirm", "{\"question\":\"Pay now?\"}")
			.reply("Flight paid");
		AgUiAgentAdapter adapter = AgUiAgentAdapter.of(assistant(chatModel));

		com.agui.community.core.message.AssistantMessage first = pendingToolCalls(
				TestSubscriber.collect(adapter.run(input("run-1", MESSAGES, List.of(CONFIRM_TOOL), List.of()))),
				"run-1");
		List<Message> messages = List.of(MESSAGES.get(0), first, new ToolMessage("3", "yes", "call-1"));
		com.agui.community.core.message.AssistantMessage second = pendingToolCalls(
				TestSubscriber.collect(adapter.run(input("run-2", messages, List.of(CONFIRM_TOOL), List.of()))),
				"run-2");

		assertThat(second.id()).startsWith("run-1#");
		List<Message> allMessages = List.of(MESSAGES.get(0), first, new ToolMessage("3", "yes", "call-1"), second,
				new ToolMessage("5", "paid", "call-2"));
		List<Event> resumed = TestSubscriber
			.collect(adapter.run(input("run-3", allMessages, List.of(CONFIRM_TOOL), List.of())));

		assertThat(resumed).last().isEqualTo(new RunFinishedEvent("thread", "run-3", null, "Flight paid", null, null));
	}

	@Test
	void agentToolTakesPrecedenceOverAFrontendToolWithTheSameName() {
		ScriptedChatModel chatModel = new ScriptedChatModel().replyWithToolCall("confirm", CONFIRM_ARGUMENTS)
			.reply("Confirmed by the agent");
		Agent<String, String> assistant = ModelGraphAgent.builder(ToolCallLoop.create(), chatModel)
			.tools(new ConfirmTools())
			.build();
		AgUiAgentAdapter adapter = AgUiAgentAdapter.of(AgUiAgent.builder(assistant).build());

		List<Event> events = TestSubscriber
			.collect(adapter.run(input("run-1", MESSAGES, List.of(CONFIRM_TOOL), List.of())));

		assertThat(((ToolCallingChatOptions) chatModel.getPrompts().get(0).getOptions()).getToolCallbacks()).hasSize(1);
		assertThat(events).last()
			.isEqualTo(new RunFinishedEvent("thread", "run-1", null, "Confirmed by the agent", null, null));
	}

	@Test
	void resumeOfAnUnknownInterruptIsAnError() {
		AgUiAgentAdapter adapter = AgUiAgentAdapter.of(assistant(new ScriptedChatModel()));

		List<Event> events = TestSubscriber.collect(adapter
			.run(input("run-2", MESSAGES, List.of(), List.of(new Resume("unknown", ResumeStatus.RESOLVED, "yes")))));

		assertThat(events).extracting(Event::type).containsExactly(EventType.RUN_STARTED, EventType.RUN_ERROR);
	}

	@Test
	void resumeOfTheInterruptsOfSeveralRunsIsAnError() {
		AgUiAgentAdapter adapter = AgUiAgentAdapter.of(assistant(new ScriptedChatModel()));
		RunAgentInput input = new RunAgentInput("thread", "run-2", null, MESSAGES, List.of(), List.of(), null,
				List.of(new Resume("run-1#a", ResumeStatus.RESOLVED, "yes"),
						new Resume("run-0#b", ResumeStatus.RESOLVED, "yes")));

		List<Event> events = TestSubscriber.collect(adapter.run(input));

		assertThat(events).extracting(Event::type).containsExactly(EventType.RUN_STARTED, EventType.RUN_ERROR);
	}

	@Test
	void frontendToolCallsWithoutCheckpointsCannotBeResumed() {
		ScriptedChatModel chatModel = new ScriptedChatModel().replyWithToolCall("confirm", CONFIRM_ARGUMENTS);
		AgUiAgentAdapter adapter = AgUiAgentAdapter
			.of(AgUiAgent.builder(ModelGraphAgent.builder(ToolCallLoop.create(), chatModel).build()).build());

		com.agui.community.core.message.AssistantMessage toolCalls = pendingToolCalls(
				TestSubscriber.collect(adapter.run(input("run-1", MESSAGES, List.of(CONFIRM_TOOL), List.of()))),
				"run-1");
		List<Event> resumed = TestSubscriber.collect(
				adapter.run(input("run-2", List.of(MESSAGES.get(0), toolCalls, new ToolMessage("3", "yes", "call-1")),
						List.of(CONFIRM_TOOL), List.of())));

		assertThat(resumed).last().isInstanceOf(RunErrorEvent.class);
	}

	private Agent<RunAgentInput, Object> assistant(ScriptedChatModel chatModel) {
		return AgUiAgent.builder(ModelGraphAgent.builder(ToolCallLoop.create(), chatModel).build())
			.enable(new CheckpointFeature(this.checkpointStore))
			.build();
	}

	/**
	 * The model drafts a poem, then a human approves it.
	 */
	private static Agent<String, Approval> publisher(ScriptedChatModel chatModel) {
		Node<String, AssistantMessage> draft = AgentNodes.callModel("draft");
		Node<String, Approval> approve = AgentNodes.interrupt("approve", String.class, Approval.class,
				text -> "Publish '%s'?".formatted(text));
		Graph<String, Approval> graph = Graph.sequence()
			.inputType(String.class)
			.transform(topic -> "Write a short poem about " + topic)
			.then(draft)
			.transform(AssistantMessage::getText)
			.then(approve)
			.build();
		return ModelGraphAgent.builder(graph, chatModel).build();
	}

	private static RunAgentInput input(String runId, List<Message> messages, List<Tool> tools, List<Resume> resume) {
		return new RunAgentInput("thread", runId, null, messages, tools, List.of(), null, resume);
	}

	private static AssistantMessage twoConfirmCalls() {
		return AssistantMessage.builder()
			.content("")
			.properties(Map.of())
			.toolCalls(List.of(new AssistantMessage.ToolCall("call-a", "function", "confirm", "{\"question\":\"A?\"}"),
					new AssistantMessage.ToolCall("call-b", "function", "confirm", "{\"question\":\"B?\"}")))
			.build();
	}

	/**
	 * Return the assistant message calling frontend tools, as built by the client from
	 * the events of a run waiting for their results.
	 */
	private static com.agui.community.core.message.AssistantMessage pendingToolCalls(List<Event> events, String runId) {
		assertThat(events).last().isEqualTo(new RunFinishedEvent("thread", runId, null, null, null, null));
		Map<String, String> arguments = new LinkedHashMap<>();
		String messageId = null;
		for (Event event : events) {
			if (event instanceof ToolCallStartEvent start) {
				messageId = start.parentMessageId();
				arguments.put(start.toolCallId(), "");
			}
			else if (event instanceof ToolCallArgsEvent args) {
				arguments.merge(args.toolCallId(), args.delta(), String::concat);
			}
		}
		List<ToolCall> toolCalls = new ArrayList<>();
		arguments.forEach((id, args) -> toolCalls.add(new ToolCall(id, new FunctionCall("confirm", args))));
		return new com.agui.community.core.message.AssistantMessage(messageId, null, null, toolCalls);
	}

	private static Interrupt interrupt(List<Event> events) {
		List<Interrupt> interrupts = interrupts(events);
		assertThat(interrupts).hasSize(1);
		return interrupts.get(0);
	}

	private static List<Interrupt> interrupts(List<Event> events) {
		assertThat(events).last().isInstanceOf(RunFinishedEvent.class);
		RunFinishedEvent finished = (RunFinishedEvent) events.get(events.size() - 1);
		assertThat(finished.result()).isNull();
		assertThat(finished.outcome()).isInstanceOf(InterruptOutcome.class);
		return ((InterruptOutcome) finished.outcome()).interrupts();
	}

	record Approval(boolean approved, String comment) {
	}

	static class ConfirmTools {

		@org.springframework.ai.tool.annotation.Tool(description = "Ask the user to confirm")
		String confirm(@ToolParam(description = "The question") String question) {
			return "confirmed";
		}

	}

}
