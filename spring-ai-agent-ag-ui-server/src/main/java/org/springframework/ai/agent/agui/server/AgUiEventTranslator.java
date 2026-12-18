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
import java.util.function.Function;
import java.util.function.Supplier;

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
import org.jspecify.annotations.Nullable;

import org.springframework.ai.agent.AgentEvent;
import org.springframework.ai.agent.RunEvent;
import org.springframework.ai.agent.model.ModelEvent;
import org.springframework.ai.chat.model.frame.ChatModelFrame;

/**
 * Translates the events of a run of a Spring AI agent to AG-UI events, keeping track of
 * the AG-UI messages in progress, so that the events of the run form a well-formed AG-UI
 * stream: a {@code RUN_STARTED} event, then the events of the run, the messages being
 * started before their content and ended before the end of the run, then a single
 * {@code RUN_FINISHED} or {@code RUN_ERROR} event.
 * <p>
 * The messages in progress are tracked per path, since the model calls of parallel
 * branches interleave. Not thread-safe: the events of a run are translated in order, by
 * its single consumer.
 *
 * @author Pascal Wilbrink
 */
final class AgUiEventTranslator {

	private static final String INTERRUPTION_NOT_SUPPORTED = "The agent run asked for input, which is not supported";

	private final String threadId;

	private final String runId;

	private final Supplier<String> messageIdGenerator;

	private final Function<Throwable, String> errorMessageConverter;

	// The messages in progress of the model call of each path
	private final Map<String, ModelCall> modelCalls = new LinkedHashMap<>();

	private boolean started;

	private boolean ended;

	AgUiEventTranslator(String threadId, String runId, Supplier<String> messageIdGenerator,
			Function<Throwable, String> errorMessageConverter) {
		this.threadId = threadId;
		this.runId = runId;
		this.messageIdGenerator = messageIdGenerator;
		this.errorMessageConverter = errorMessageConverter;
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
		else if (event instanceof RunEvent.RunCompletedEvent runCompleted) {
			end(events);
			events.add(new RunFinishedEvent(this.threadId, this.runId, null, runCompleted.output(), null, null));
		}
		else if (event instanceof RunEvent.RunFailedEvent runFailed) {
			end(events);
			events.add(new RunErrorEvent(this.errorMessageConverter.apply(runFailed.error())));
		}
		else if (event instanceof RunEvent.RunInterruptedEvent) {
			end(events);
			events.add(new RunErrorEvent(INTERRUPTION_NOT_SUPPORTED));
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
		this.ended = true;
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

		private boolean textStreamed;

		private @Nullable String reasoningMessageId;

		private boolean reasoningStreamed;

		void textDelta(String text, List<Event> events) {
			if (this.textMessageId == null) {
				endReasoning(events);
				this.textMessageId = AgUiEventTranslator.this.messageIdGenerator.get();
				this.textStreamed = true;
				events.add(new TextMessageStartEvent(this.textMessageId, Role.ASSISTANT));
			}
			if (!text.isEmpty()) {
				events.add(new TextMessageContentEvent(this.textMessageId, text));
			}
		}

		void textComplete(String text, List<Event> events) {
			if (this.textStreamed) {
				endText(events);
			}
			else if (!text.isEmpty()) {
				String messageId = AgUiEventTranslator.this.messageIdGenerator.get();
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

}
