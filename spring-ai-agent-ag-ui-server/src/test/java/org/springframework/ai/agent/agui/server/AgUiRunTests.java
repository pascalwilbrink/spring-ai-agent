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

import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.event.CustomEvent;
import com.agui.community.core.event.Event;
import com.agui.community.core.event.EventType;
import com.agui.community.core.event.JsonPatchOperation;
import com.agui.community.core.event.MessagesSnapshotEvent;
import com.agui.community.core.event.RunFinishedEvent;
import com.agui.community.core.event.StateDeltaEvent;
import com.agui.community.core.event.StateSnapshotEvent;
import com.agui.community.core.event.StepFinishedEvent;
import com.agui.community.core.event.StepStartedEvent;
import com.agui.community.core.interrupt.InterruptOutcome;
import com.agui.community.core.interrupt.Resume;
import com.agui.community.core.interrupt.ResumeStatus;
import com.agui.community.core.message.Message;
import com.agui.community.core.message.UserMessage;
import org.junit.jupiter.api.Test;

import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.checkpoint.CheckpointFeature;
import org.springframework.ai.agent.checkpoint.InMemoryCheckpointStore;
import org.springframework.ai.agent.graph.ModelGraphAgent;
import org.springframework.ai.agent.graph.builtins.AgentNodes;
import org.springframework.ai.agent.graph.builtins.ToolCallLoop;
import org.springframework.ai.agent.session.SessionFeature;
import org.springframework.ai.agent.test.ScriptedChatModel;
import org.springframework.ai.graph.Graph;
import org.springframework.ai.graph.Node;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Shared state, steps, custom events and messages snapshots of AG-UI runs.
 *
 * @author Pascal Wilbrink
 */
class AgUiRunTests {

	private static final List<Message> MESSAGES = List.of(new UserMessage("1", "Lyon"));

	@Test
	void stateChangesArePublishedAsDeltasFromTheStateOfTheRequest() {
		Node<String, String> addStop = AgentNodes.builder("addStop")
			.inputType(String.class)
			.outputType(String.class)
			.action((city, context) -> {
				AgUiRun run = AgUiRun.from(context);
				Itinerary itinerary = run.updateState(Itinerary.class, current -> current.withStop(city));
				run.publishCustomEvent("progress", Map.of("stops", itinerary.stops().size()));
				return String.join(", ", itinerary.stops());
			})
			.build();
		Agent<RunAgentInput, Object> agent = AgUiAgent.builder(graphAgent(addStop)).build();
		RunAgentInput input = new RunAgentInput("thread", "run", Map.of("stops", List.of("Paris")), MESSAGES, List.of(),
				List.of(), null);

		List<Event> events = TestSubscriber.collect(AgUiAgentAdapter.of(agent).run(input));

		assertThat(events).filteredOn(StateDeltaEvent.class::isInstance)
			.containsExactly(new StateDeltaEvent(
					List.of(new JsonPatchOperation("replace", "/stops", List.of("Paris", "Lyon")))));
		assertThat(events).filteredOn(CustomEvent.class::isInstance)
			.containsExactly(new CustomEvent("progress", Map.of("stops", 2)));
		assertThat(events).last().isEqualTo(new RunFinishedEvent("thread", "run", null, "Paris, Lyon", null, null));
	}

	@Test
	void firstStateChangeWithoutStateInTheRequestIsASnapshot() {
		Node<String, String> addStop = AgentNodes.builder("addStop")
			.inputType(String.class)
			.outputType(String.class)
			.action((city, context) -> {
				AgUiRun run = AgUiRun.from(context);
				assertThat(run.getState()).isNull();
				run.setState(new Itinerary(List.of(city)));
				run.setState(new Itinerary(List.of(city, "Nice")));
				return city;
			})
			.build();
		Agent<RunAgentInput, Object> agent = AgUiAgent.builder(graphAgent(addStop)).build();

		List<Event> events = TestSubscriber.collect(AgUiAgentAdapter.of(agent).run(input("run", null, List.of())));

		assertThat(events)
			.filteredOn(event -> event.type() == EventType.STATE_SNAPSHOT || event.type() == EventType.STATE_DELTA)
			.containsExactly(new StateSnapshotEvent(Map.of("stops", List.of("Lyon"))),
					new StateDeltaEvent(List.of(new JsonPatchOperation("replace", "/stops", List.of("Lyon", "Nice")))));
	}

	@Test
	void stateIsCheckpointedAndReplacedByTheStateOfTheResumeRequest() {
		List<Itinerary> seen = new ArrayList<>();
		Node<String, String> addStop = AgentNodes.builder("addStop")
			.inputType(String.class)
			.outputType(String.class)
			.action((city, context) -> {
				AgUiRun.from(context)
					.updateState(Itinerary.class,
							current -> (current != null) ? current.withStop(city) : new Itinerary(List.of(city)));
				return city;
			})
			.build();
		Node<String, String> confirm = AgentNodes.interrupt("confirm", String.class, String.class, city -> "Sure?");
		Node<String, String> read = AgentNodes.builder("read")
			.inputType(String.class)
			.outputType(String.class)
			.action((answer, context) -> {
				seen.add(AgUiRun.from(context).getState(Itinerary.class));
				return answer;
			})
			.build();
		Graph<String, String> graph = Graph.sequence()
			.inputType(String.class)
			.then(addStop)
			.then(confirm)
			.then(read)
			.build();
		Agent<RunAgentInput, Object> agent = AgUiAgent
			.builder(ModelGraphAgent.builder(graph, new ScriptedChatModel()).build())
			.enable(new CheckpointFeature(new InMemoryCheckpointStore()))
			.build();
		AgUiAgentAdapter adapter = AgUiAgentAdapter.of(agent);

		// Resumed without state: the checkpointed state
		String interruptId = interruptId(adapter, "run-1");
		TestSubscriber
			.collect(adapter.run(input("run-2", null, List.of(new Resume(interruptId, ResumeStatus.RESOLVED, "yes")))));
		// Resumed with the state of the client
		String otherInterruptId = interruptId(adapter, "run-3");
		TestSubscriber.collect(adapter.run(input("run-4", Map.of("stops", List.of("Nice")),
				List.of(new Resume(otherInterruptId, ResumeStatus.RESOLVED, "yes")))));

		assertThat(seen).containsExactly(new Itinerary(List.of("Lyon")), new Itinerary(List.of("Nice")));
	}

	@Test
	void nodesAndSubagentsAreSteps() {
		Agent<String, String> researcher = ModelGraphAgent
			.builder(ToolCallLoop.create(), new ScriptedChatModel().reply("Notes"))
			.build();
		Graph<String, String> graph = Graph.sequence()
			.inputType(String.class)
			.then(AgentNodes.subAgent("researcher", researcher))
			.build();
		Agent<RunAgentInput, Object> agent = AgUiAgent
			.builder(ModelGraphAgent.builder(graph, new ScriptedChatModel()).build())
			.build();

		List<Event> events = TestSubscriber.collect(AgUiAgentAdapter.of(agent).run(input("run", null, List.of())));

		List<String> steps = events.stream()
			.filter(event -> event instanceof StepStartedEvent || event instanceof StepFinishedEvent)
			.map(event -> (event instanceof StepStartedEvent started) ? "+" + started.stepName()
					: "-" + ((StepFinishedEvent) event).stepName())
			.toList();
		// The node running the subagent and the subagent are the same step
		assertThat(steps).containsExactly("+researcher", "+researcher/nodeSendInput", "-researcher/nodeSendInput",
				"-researcher");
		assertThat(events).last().isEqualTo(new RunFinishedEvent("thread", "run", null, "Notes", null, null));
	}

	@Test
	void stepsCanBeDisabled() {
		Agent<RunAgentInput, Object> agent = AgUiAgent
			.builder(ModelGraphAgent.builder(ToolCallLoop.create(), new ScriptedChatModel().reply("Hi")).build())
			.build();

		List<Event> events = TestSubscriber
			.collect(AgUiAgentAdapter.builder(agent).steps(false).build().run(input("run", null, List.of())));

		assertThat(events).noneMatch(event -> event instanceof StepStartedEvent || event instanceof StepFinishedEvent);
	}

	@Test
	void conversationIsSnapshotWithTheServerHistoryMode() {
		ScriptedChatModel chatModel = new ScriptedChatModel().reply("Hello").reply("Welcome back");
		Agent<RunAgentInput, Object> agent = AgUiAgent
			.builder(ModelGraphAgent.builder(ToolCallLoop.create(), chatModel).build())
			.historyMode(HistoryMode.SERVER)
			.enable(new SessionFeature(DefaultSessionService.builder()
				.sessionRepository(InMemorySessionRepository.builder().build())
				.build()))
			.build();
		AgUiAgentAdapter adapter = AgUiAgentAdapter.builder(agent).steps(false).build();

		TestSubscriber.collect(adapter.run(input("run-1", null, List.of())));
		List<Event> events = TestSubscriber.collect(adapter.run(input("run-2", null, List.of())));

		assertThat(events).filteredOn(MessagesSnapshotEvent.class::isInstance)
			.singleElement()
			.isInstanceOfSatisfying(MessagesSnapshotEvent.class,
					snapshot -> assertThat(snapshot.messages()).extracting(Message::content)
						.containsExactly("Lyon", "Hello", "Lyon", "Welcome back"));
		assertThat(events.get(events.size() - 2)).isInstanceOf(MessagesSnapshotEvent.class);
	}

	@Test
	void conversationIsNotSnapshotWithTheClientHistoryModeByDefault() {
		Agent<RunAgentInput, Object> agent = AgUiAgent
			.builder(ModelGraphAgent.builder(ToolCallLoop.create(), new ScriptedChatModel().reply("Hi")).build())
			.build();

		List<Event> events = TestSubscriber.collect(AgUiAgentAdapter.of(agent).run(input("run", null, List.of())));

		assertThat(events).noneMatch(MessagesSnapshotEvent.class::isInstance);
	}

	private static String interruptId(AgUiAgentAdapter adapter, String runId) {
		List<Event> events = TestSubscriber.collect(adapter.run(input(runId, null, List.of())));
		return ((InterruptOutcome) ((RunFinishedEvent) events.get(events.size() - 1)).outcome()).interrupts()
			.get(0)
			.id();
	}

	private static Agent<String, String> graphAgent(Node<String, String> node) {
		Graph<String, String> graph = Graph.sequence().inputType(String.class).then(node).build();
		return ModelGraphAgent.builder(graph, new ScriptedChatModel()).build();
	}

	private static RunAgentInput input(String runId, Object state, List<Resume> resume) {
		return new RunAgentInput("thread", runId, state, MESSAGES, List.of(), List.of(), null, resume);
	}

	record Itinerary(List<String> stops) {

		Itinerary withStop(String stop) {
			List<String> result = new ArrayList<>(this.stops);
			result.add(stop);
			return new Itinerary(result);
		}

	}

}
