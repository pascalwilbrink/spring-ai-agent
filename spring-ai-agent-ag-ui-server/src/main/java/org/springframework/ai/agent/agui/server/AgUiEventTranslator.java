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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import com.agui.community.core.event.CustomEvent;
import com.agui.community.core.event.Event;
import com.agui.community.core.event.JsonPatchOperation;
import com.agui.community.core.event.MessagesSnapshotEvent;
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
import com.agui.community.core.message.Role;
import com.agui.community.core.message.ToolCall;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.ai.agent.AgentEvent;
import org.springframework.ai.agent.AgentLifecycleEvent;
import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.RunEvent;
import org.springframework.ai.agent.graph.NodeEvent;
import org.springframework.ai.agent.model.ModelEvent;
import org.springframework.ai.agent.tools.ToolEvent;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.frame.ChatModelFrame;

/**
 * Translates the events of a run of a Spring AI agent to AG-UI events, keeping track of
 * the AG-UI messages in progress, so that the events of the run form a well-formed AG-UI
 * stream: a {@code RUN_STARTED} event, then the events of the run, the messages being
 * started before their content and ended before the end of the run, then a single
 * {@code RUN_FINISHED} or {@code RUN_ERROR} event.
 * <p>
 * The messages in progress are tracked per path, since the model calls of parallel
 * branches interleave.
 * <p>
 * The tool calls requested by a model call are published with their id, as soon as the
 * model call returns them, as the tool calls of its assistant message, whose text, if
 * any, is the one of the model call. Since the {@link ToolEvent tool events} have no id,
 * the execution of a tool call is matched with the first requested tool call with the
 * same name and arguments, on the same path if any, and its result is published with its
 * id. A tool call executed without being requested by a model call, for example by an
 * interceptor, is published when it starts, with an id of its own.
 * <p>
 * An interrupted run finishes with an interrupt outcome. A tool call interrupted by an
 * {@link InteractionRequiredException} has no result, and its id is the
 * {@link Interrupt#toolCallId() tool call id} of the interrupt. A run waiting for the
 * results of frontend tool calls, executed by the client, finishes without outcome
 * instead, the client finding the tool calls without result, and their results, which the
 * client already has, are not published when the run is resumed.
 * <p>
 * When {@link #steps(String) enabled}, the nodes of graphs and the subagents are steps,
 * named after their path relative to the given root path. Changes of the state of an
 * {@link AgUiRun} are published as a {@code STATE_DELTA} from the last state known by the
 * client, if any, or else as a {@code STATE_SNAPSHOT}.
 * <p>
 * Not thread-safe: the events of a run are translated in order, by its single consumer.
 *
 * @author Pascal Wilbrink
 */
final class AgUiEventTranslator {

	private static final JsonMapper JSON_MAPPER = JsonMapper.shared();

	private final String threadId;

	private final String runId;

	private final Supplier<String> messageIdGenerator;

	private final Function<Throwable, String> errorMessageConverter;

	private final Function<Exception, String> toolErrorMessageConverter;

	private final Set<String> frontendToolNames;

	// The tool calls requested by the model, not executed yet
	private final List<ToolCallRef> requestedToolCalls = new ArrayList<>();

	// The tool calls being executed
	private final List<ToolCallRef> executingToolCalls = new ArrayList<>();

	// The messages in progress of the model call of each path
	private final Map<String, ModelCall> modelCalls = new LinkedHashMap<>();

	// The last tool call interrupted by an InteractionRequiredException
	private @Nullable ToolCallRef interruptedToolCall;

	private @Nullable String runIdOfMessages;

	// The path steps are relative to, or null if steps are not published
	private @Nullable String stepRootPath;

	private final Set<String> openSteps = new LinkedHashSet<>();

	// The last state known by the client
	private @Nullable JsonNode state;

	private boolean started;

	private boolean ended;

	AgUiEventTranslator(String threadId, String runId, Supplier<String> messageIdGenerator,
			Function<Throwable, String> errorMessageConverter, Function<Exception, String> toolErrorMessageConverter) {
		this(threadId, runId, messageIdGenerator, errorMessageConverter, toolErrorMessageConverter, Set.of());
	}

	AgUiEventTranslator(String threadId, String runId, Supplier<String> messageIdGenerator,
			Function<Throwable, String> errorMessageConverter, Function<Exception, String> toolErrorMessageConverter,
			Set<String> frontendToolNames) {
		this.threadId = threadId;
		this.runId = runId;
		this.messageIdGenerator = messageIdGenerator;
		this.errorMessageConverter = errorMessageConverter;
		this.toolErrorMessageConverter = toolErrorMessageConverter;
		this.frontendToolNames = frontendToolNames;
	}

	/**
	 * Publish the nodes of graphs and the subagents as steps.
	 * @param rootPath the path step names are relative to, the agents at this path or
	 * above not being steps
	 */
	void steps(String rootPath) {
		this.stepRootPath = rootPath;
	}

	/**
	 * Prefix the ids of the assistant messages with the given run id, so that the request
	 * sending back the results of the frontend tool calls of a message resumes the run.
	 * @param runId the id of the run, the one of the interrupted run when resuming it
	 */
	void runIdOfMessages(String runId) {
		this.runIdOfMessages = runId;
	}

	/**
	 * Register the state known by the client, from which state changes are published as
	 * deltas.
	 * @param state the state of the AG-UI request, if any
	 */
	void state(@Nullable Object state) {
		this.state = (state != null) ? JSON_MAPPER.valueToTree(state) : null;
	}

	/**
	 * Register tool calls already published, typically the ones of the last assistant
	 * message sent by the client when resuming a run, so that the tool calls executed
	 * again keep their id.
	 * @param toolCalls the tool calls
	 */
	void requestedToolCalls(List<ToolCall> toolCalls) {
		for (ToolCall toolCall : toolCalls) {
			if (toolCall.id() != null && toolCall.function() != null && toolCall.function().name() != null) {
				this.requestedToolCalls.add(new ToolCallRef(toolCall.id(), null, toolCall.function().name(),
						nonNull(toolCall.function().arguments())));
			}
		}
	}

	/**
	 * Translate an event of the run.
	 * @param event the event
	 * @return the AG-UI events, possibly none
	 */
	List<Event> translate(AgentEvent event) {
		if (this.ended) {
			return List.of();
		}
		List<Event> events = new ArrayList<>();
		start(events);
		if (event instanceof ModelEvent.ModelCallStartedEvent callStarted) {
			endModelCall(callStarted.path(), events);
		}
		else if (event instanceof ModelEvent.ModelFrameEvent frameEvent) {
			translateFrame(frameEvent.path(), frameEvent.frame(), events);
		}
		else if (event instanceof ModelEvent.ModelCallCompletedEvent callCompleted) {
			endModelCall(callCompleted.path(), events);
		}
		else if (event instanceof ModelEvent.ModelCallFailedEvent callFailed) {
			endModelCall(callFailed.path(), events);
		}
		else if (event instanceof ToolEvent.ToolCallStartedEvent toolStarted) {
			toolCallStarted(toolStarted, events);
		}
		else if (event instanceof ToolEvent.ToolCallCompletedEvent toolCompleted) {
			toolCallEnded(toolCompleted.path(), toolCompleted.name(), toolCompleted.arguments(),
					(toolCompleted.result() != null) ? toolCompleted.result() : "", events);
		}
		else if (event instanceof ToolEvent.ToolCallFailedEvent toolFailed
				&& toolFailed.error() instanceof InteractionRequiredException) {
			this.interruptedToolCall = take(this.executingToolCalls, toolFailed.path(), toolFailed.name(),
					nonNull(toolFailed.arguments()));
		}
		else if (event instanceof ToolEvent.ToolCallFailedEvent toolFailed) {
			toolCallEnded(toolFailed.path(), toolFailed.name(), toolFailed.arguments(),
					this.toolErrorMessageConverter.apply(toolFailed.error()), events);
		}
		else if (event instanceof NodeEvent.NodeStartedEvent nodeStarted) {
			startStep(stepName(nodeStarted.path(), nodeStarted.node()), events);
		}
		else if (event instanceof NodeEvent.NodeCompletedEvent nodeCompleted) {
			finishStep(stepName(nodeCompleted.path(), nodeCompleted.node()), events);
		}
		else if (event instanceof NodeEvent.NodeFailedEvent nodeFailed) {
			finishStep(stepName(nodeFailed.path(), nodeFailed.node()), events);
		}
		else if (event instanceof AgentLifecycleEvent.AgentStartedEvent
				|| event instanceof AgentLifecycleEvent.AgentResumedEvent) {
			startStep(stepName(event.path(), null), events);
		}
		else if (event instanceof AgentLifecycleEvent) {
			finishStep(stepName(event.path(), null), events);
		}
		else if (event instanceof AgUiRunEvent.StateChanged stateChanged) {
			stateChanged(stateChanged.state(), events);
		}
		else if (event instanceof AgUiRunEvent.Custom custom) {
			events.add(new CustomEvent(custom.name(), custom.value()));
		}
		else if (event instanceof AgUiRunEvent.MessagesSnapshot snapshot) {
			events.add(new MessagesSnapshotEvent(
					MessageConverter.toAgUiMessages(snapshot.messages(), this.messageIdGenerator)));
		}
		else if (event instanceof RunEvent.RunCompletedEvent runCompleted) {
			end(events);
			events.add(new RunFinishedEvent(this.threadId, this.runId, null, runCompleted.output(), null, null));
		}
		else if (event instanceof RunEvent.RunFailedEvent runFailed) {
			end(events);
			events.add(new RunErrorEvent(this.errorMessageConverter.apply(runFailed.error())));
		}
		else if (event instanceof RunEvent.RunInterruptedEvent runInterrupted
				&& runInterrupted.payload() instanceof FrontendToolCalls) {
			end(events);
			// The client finds the calls of its tools without result
			events.add(new RunFinishedEvent(this.threadId, this.runId, null, null, null, null));
		}
		else if (event instanceof RunEvent.RunInterruptedEvent runInterrupted) {
			end(events);
			List<Interrupt> interrupts = Interrupts.of(runInterrupted.runId(), runInterrupted.payload());
			if (interrupts.size() == 1 && interrupts.get(0).toolCallId() == null && this.interruptedToolCall != null) {
				interrupts = List.of(Interrupts.withToolCallId(interrupts.get(0), this.interruptedToolCall.id()));
			}
			events.add(new RunFinishedEvent(this.threadId, this.runId, new InterruptOutcome(interrupts), null, null,
					null));
		}
		return events;
	}

	/**
	 * Translate the end of the events of the run, which normally follows a terminal
	 * event: otherwise the AG-UI run ends with an error.
	 * @return the AG-UI events, possibly none
	 */
	List<Event> complete() {
		return fail(new IllegalStateException("Run " + this.runId + " ended without a result"));
	}

	/**
	 * Translate a failure of the run, reported unless the AG-UI run already ended, for
	 * example with the failure of the run thrown after its {@code RunFailedEvent}.
	 * @param failure the failure
	 * @return the AG-UI events, possibly none
	 */
	List<Event> fail(Throwable failure) {
		if (this.ended) {
			return List.of();
		}
		List<Event> events = new ArrayList<>();
		start(events);
		end(events);
		events.add(new RunErrorEvent(this.errorMessageConverter.apply(failure)));
		return events;
	}

	private void start(List<Event> events) {
		if (!this.started) {
			this.started = true;
			events.add(new RunStartedEvent(this.threadId, this.runId));
		}
	}

	private void end(List<Event> events) {
		for (ModelCall modelCall : this.modelCalls.values()) {
			modelCall.endMessages(events);
		}
		this.modelCalls.clear();
		List<String> steps = new ArrayList<>(this.openSteps);
		for (int i = steps.size() - 1; i >= 0; i--) {
			events.add(new StepFinishedEvent(steps.get(i)));
		}
		this.openSteps.clear();
		this.ended = true;
	}

	/**
	 * Return the name of the step of the given node, or of the subagent at the given path
	 * if {@code node} is {@code null}, or {@code null} if it is not a step.
	 */
	private @Nullable String stepName(String path, @Nullable String node) {
		String rootPath = this.stepRootPath;
		if (rootPath == null || !path.startsWith(rootPath)) {
			return null;
		}
		String relativePath = path.substring(rootPath.length());
		if (node != null) {
			return relativePath + node;
		}
		// The path of a subagent ends with '/'
		return relativePath.isEmpty() ? null : relativePath.substring(0, relativePath.length() - 1);
	}

	private void startStep(@Nullable String name, List<Event> events) {
		if (name != null && this.openSteps.add(name)) {
			events.add(new StepStartedEvent(name));
		}
	}

	private void finishStep(@Nullable String name, List<Event> events) {
		if (name != null && this.openSteps.remove(name)) {
			events.add(new StepFinishedEvent(name));
		}
	}

	private void stateChanged(JsonNode newState, List<Event> events) {
		JsonNode previous = this.state;
		this.state = newState;
		if (previous == null) {
			events.add(new StateSnapshotEvent(JSON_MAPPER.treeToValue(newState, Object.class)));
			return;
		}
		List<JsonPatchOperation> operations = JsonPatches.diff(previous, newState, JSON_MAPPER);
		if (!operations.isEmpty()) {
			events.add(new StateDeltaEvent(operations));
		}
	}

	private void endModelCall(String path, List<Event> events) {
		ModelCall modelCall = this.modelCalls.remove(path);
		if (modelCall != null) {
			modelCall.endMessages(events);
		}
	}

	private void translateFrame(String path, ChatModelFrame.Content frame, List<Event> events) {
		ModelCall modelCall = this.modelCalls.computeIfAbsent(path, key -> new ModelCall());
		if (frame instanceof ChatModelFrame.TextDelta delta) {
			modelCall.textDelta(delta.text(), events);
		}
		else if (frame instanceof ChatModelFrame.TextComplete complete) {
			modelCall.textComplete(complete.text(), events);
		}
		else if (frame instanceof ChatModelFrame.ReasoningDelta delta) {
			modelCall.reasoningDelta(reasoningText(delta.text(), delta.summary()), events);
		}
		else if (frame instanceof ChatModelFrame.ReasoningComplete complete) {
			modelCall.reasoningComplete(reasoningText(complete.text(), complete.summary()), events);
		}
		else if (frame instanceof ChatModelFrame.ToolCallComplete complete) {
			toolCallRequested(path, modelCall, complete.toolCall(), events);
		}
	}

	/**
	 * Return a new id of assistant message.
	 */
	private String assistantMessageId() {
		String id = this.messageIdGenerator.get();
		return (this.runIdOfMessages != null) ? Interrupts.messageId(this.runIdOfMessages, id) : id;
	}

	private void toolCallRequested(String path, ModelCall modelCall, AssistantMessage.ToolCall toolCall,
			List<Event> events) {
		String id = (toolCall.id() != null && !toolCall.id().isEmpty()) ? toolCall.id() : this.messageIdGenerator.get();
		ToolCallRef ref = new ToolCallRef(id, path, toolCall.name(), nonNull(toolCall.arguments()));
		publishToolCall(ref, modelCall.assistantMessageId(), events);
		this.requestedToolCalls.add(ref);
	}

	private void toolCallStarted(ToolEvent.ToolCallStartedEvent event, List<Event> events) {
		String arguments = nonNull(event.arguments());
		ToolCallRef ref = take(this.requestedToolCalls, event.path(), event.name(), arguments);
		if (ref == null) {
			ref = new ToolCallRef(this.messageIdGenerator.get(), event.path(), event.name(), arguments);
			publishToolCall(ref, (this.runIdOfMessages != null) ? assistantMessageId() : null, events);
		}
		this.executingToolCalls.add(ref);
	}

	private void toolCallEnded(String path, String name, @Nullable String arguments, String content,
			List<Event> events) {
		ToolCallRef ref = take(this.executingToolCalls, path, name, nonNull(arguments));
		if (ref != null && !this.frontendToolNames.contains(name)) {
			events
				.add(new ToolCallResultEvent(this.messageIdGenerator.get(), ref.id(), content, Role.TOOL, null, null));
		}
	}

	private static void publishToolCall(ToolCallRef ref, @Nullable String parentMessageId, List<Event> events) {
		events.add(new ToolCallStartEvent(ref.id(), ref.name(), parentMessageId, null, null));
		if (!ref.arguments().isEmpty()) {
			events.add(new ToolCallArgsEvent(ref.id(), ref.arguments()));
		}
		events.add(new ToolCallEndEvent(ref.id()));
	}

	/**
	 * Remove and return the first tool call with the given name and arguments, on the
	 * given path if any.
	 */
	private static @Nullable ToolCallRef take(List<ToolCallRef> toolCalls, String path, String name, String arguments) {
		ToolCallRef match = null;
		for (ToolCallRef ref : toolCalls) {
			if (ref.name().equals(name) && ref.arguments().equals(arguments)) {
				if (path.equals(ref.path())) {
					match = ref;
					break;
				}
				if (match == null) {
					match = ref;
				}
			}
		}
		if (match != null) {
			for (Iterator<ToolCallRef> iterator = toolCalls.iterator(); iterator.hasNext();) {
				if (iterator.next() == match) {
					iterator.remove();
					break;
				}
			}
		}
		return match;
	}

	private static String nonNull(@Nullable String text) {
		return (text != null) ? text : "";
	}

	private static String reasoningText(@Nullable String text, @Nullable String summary) {
		if (text != null && !text.isEmpty()) {
			return text;
		}
		return (summary != null) ? summary : "";
	}

	/**
	 * The AG-UI messages of a model call. With model streaming, its deltas open messages,
	 * and its complete frames end them, while without model streaming each complete frame
	 * is a whole message.
	 */
	private final class ModelCall {

		private @Nullable String textMessageId;

		// The id of the assistant message of the model call, the one of its text if any
		private @Nullable String assistantMessageId;

		private boolean textStreamed;

		private @Nullable String reasoningMessageId;

		private boolean reasoningStreamed;

		void textDelta(String text, List<Event> events) {
			if (text.isEmpty()) {
				return;
			}
			if (this.textMessageId == null) {
				endReasoning(events);
				this.textMessageId = AgUiEventTranslator.this.assistantMessageId();
				this.assistantMessageId = this.textMessageId;
				this.textStreamed = true;
				events.add(new TextMessageStartEvent(this.textMessageId, Role.ASSISTANT));
			}
			events.add(new TextMessageContentEvent(this.textMessageId, text));
		}

		void textComplete(String text, List<Event> events) {
			if (this.textStreamed) {
				endText(events);
			}
			else if (!text.isEmpty()) {
				String messageId = AgUiEventTranslator.this.assistantMessageId();
				this.assistantMessageId = messageId;
				events.add(new TextMessageStartEvent(messageId, Role.ASSISTANT));
				events.add(new TextMessageContentEvent(messageId, text));
				events.add(new TextMessageEndEvent(messageId));
			}
		}

		void reasoningDelta(String text, List<Event> events) {
			if (text.isEmpty()) {
				return;
			}
			if (this.reasoningMessageId == null) {
				endText(events);
				this.reasoningMessageId = AgUiEventTranslator.this.messageIdGenerator.get();
				this.reasoningStreamed = true;
				events.add(new ReasoningStartEvent(this.reasoningMessageId));
				events.add(new ReasoningMessageStartEvent(this.reasoningMessageId));
			}
			events.add(new ReasoningMessageContentEvent(this.reasoningMessageId, text));
		}

		void reasoningComplete(String text, List<Event> events) {
			if (this.reasoningStreamed) {
				endReasoning(events);
			}
			else if (!text.isEmpty()) {
				String messageId = AgUiEventTranslator.this.messageIdGenerator.get();
				events.add(new ReasoningStartEvent(messageId));
				events.add(new ReasoningMessageStartEvent(messageId));
				events.add(new ReasoningMessageContentEvent(messageId, text));
				events.add(new ReasoningMessageEndEvent(messageId));
				events.add(new ReasoningEndEvent(messageId));
			}
		}

		String assistantMessageId() {
			if (this.assistantMessageId == null) {
				this.assistantMessageId = AgUiEventTranslator.this.assistantMessageId();
			}
			return this.assistantMessageId;
		}

		void endMessages(List<Event> events) {
			endText(events);
			endReasoning(events);
		}

		private void endText(List<Event> events) {
			if (this.textMessageId != null) {
				events.add(new TextMessageEndEvent(this.textMessageId));
				this.textMessageId = null;
			}
		}

		private void endReasoning(List<Event> events) {
			if (this.reasoningMessageId != null) {
				events.add(new ReasoningMessageEndEvent(this.reasoningMessageId));
				events.add(new ReasoningEndEvent(this.reasoningMessageId));
				this.reasoningMessageId = null;
			}
		}

	}

	/**
	 * A tool call, with the id it is published with.
	 */
	private record ToolCallRef(String id, @Nullable String path, String name, String arguments) {

	}

}
