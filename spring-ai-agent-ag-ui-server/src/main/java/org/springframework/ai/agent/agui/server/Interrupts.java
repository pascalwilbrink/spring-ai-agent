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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.agui.community.core.interrupt.Interrupt;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.agent.RunIdentification;

/**
 * Helpers for the AG-UI interrupts of runs. The id of an interrupt identifies the
 * interrupted run, so that a later AG-UI request, with another run id, resumes it, and
 * the frontend tool call it waits for, if any.
 *
 * @author Pascal Wilbrink
 */
final class Interrupts {

	/**
	 * The reason of the interrupt of a frontend tool call.
	 */
	static final String TOOL_CALL_REASON = "tool_call";

	/**
	 * The reason of other interrupts.
	 */
	static final String INPUT_REQUIRED_REASON = "input_required";

	private static final char SEPARATOR = '#';

	private static final String TOOL_CALL_PREFIX = "t.";

	private Interrupts() {
	}

	/**
	 * Create a new interrupt id for the given run.
	 * @param runId the interrupted run
	 * @return the id
	 */
	static String id(RunIdentification runId) {
		return runId.runId() + SEPARATOR + UUID.randomUUID();
	}

	/**
	 * Create the interrupt id of a frontend tool call of the given run.
	 * @param runId the interrupted run
	 * @param toolCallKey the key of the frontend tool call, see
	 * {@link FrontendTools#key(FrontendToolCall)}
	 * @return the id
	 */
	static String toolCallId(RunIdentification runId, String toolCallKey) {
		return runId.runId() + SEPARATOR + TOOL_CALL_PREFIX
				+ Base64.getUrlEncoder().withoutPadding().encodeToString(toolCallKey.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Return the id of the run interrupted by the given interrupt, or {@code null} if the
	 * interrupt id was not created by this class.
	 * @param interruptId the interrupt id
	 * @return the run id
	 */
	static @Nullable String runId(@Nullable String interruptId) {
		if (interruptId == null) {
			return null;
		}
		int index = interruptId.lastIndexOf(SEPARATOR);
		return (index > 0) ? interruptId.substring(0, index) : null;
	}

	/**
	 * Return the key of the frontend tool call the given interrupt waits for, or
	 * {@code null} if it is not the interrupt of a frontend tool call.
	 * @param interruptId the interrupt id
	 * @return the key of the tool call
	 */
	static @Nullable String toolCallKey(@Nullable String interruptId) {
		if (interruptId == null) {
			return null;
		}
		String suffix = interruptId.substring(interruptId.lastIndexOf(SEPARATOR) + 1);
		if (!suffix.startsWith(TOOL_CALL_PREFIX)) {
			return null;
		}
		try {
			return new String(Base64.getUrlDecoder().decode(suffix.substring(TOOL_CALL_PREFIX.length())),
					StandardCharsets.UTF_8);
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	/**
	 * Return the default interrupt for the given payload of an
	 * {@link org.springframework.ai.agent.InteractionRequiredException}, or of one of the
	 * {@link FrontendToolCalls}.
	 * @param id the id of the interrupt
	 * @param payload the payload
	 * @return the interrupt
	 */
	static Interrupt of(String id, @Nullable Object payload) {
		if (payload instanceof Interrupt interrupt) {
			return withId(interrupt, id);
		}
		if (payload instanceof FrontendToolCall toolCall) {
			Map<String, Object> metadata = new LinkedHashMap<>();
			metadata.put("toolName", toolCall.name());
			metadata.put("arguments", toolCall.arguments());
			return new Interrupt(id, TOOL_CALL_REASON, null, toolCall.id(), null, null, metadata);
		}
		if (payload instanceof String message) {
			return new Interrupt(id, INPUT_REQUIRED_REASON, message);
		}
		return new Interrupt(id, INPUT_REQUIRED_REASON, null, null, null, null, payload);
	}

	/**
	 * Return the interrupts of the given payload of a {@code RunInterruptedEvent}: the
	 * interrupts set by an {@link AgUiAgent}, or else a default interrupt.
	 * @param runId the interrupted run
	 * @param payload the payload
	 * @return the interrupts
	 */
	static List<Interrupt> of(RunIdentification runId, @Nullable Object payload) {
		if (payload instanceof Interrupt interrupt) {
			return List.of(interrupt);
		}
		if (payload instanceof List<?> list && !list.isEmpty() && list.stream().allMatch(Interrupt.class::isInstance)) {
			List<Interrupt> interrupts = new ArrayList<>(list.size());
			list.forEach(item -> interrupts.add((Interrupt) item));
			return interrupts;
		}
		return List.of(of(id(runId), payload));
	}

	/**
	 * Return a copy of the given interrupt with the given id.
	 */
	static Interrupt withId(Interrupt interrupt, String id) {
		return new Interrupt(id, interrupt.reason(), interrupt.message(), interrupt.toolCallId(),
				interrupt.responseSchema(), interrupt.expiresAt(), interrupt.metadata());
	}

	/**
	 * Return a copy of the given interrupt with the given tool call id.
	 */
	static Interrupt withToolCallId(Interrupt interrupt, @Nullable String toolCallId) {
		return new Interrupt(interrupt.id(), interrupt.reason(), interrupt.message(), toolCallId,
				interrupt.responseSchema(), interrupt.expiresAt(), interrupt.metadata());
	}

}
