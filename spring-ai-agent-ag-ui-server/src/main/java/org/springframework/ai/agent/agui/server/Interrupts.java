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
import java.util.UUID;

import com.agui.community.core.interrupt.Interrupt;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.agent.RunIdentification;

/**
 * Helpers for the AG-UI interrupts of runs. The id of an interrupt identifies the
 * interrupted run, so that a later AG-UI request, with another run id, resumes it. So
 * does the id of the assistant message calling frontend tools, so that a later request
 * with their results resumes the run.
 *
 * @author Pascal Wilbrink
 */
final class Interrupts {

	/**
	 * The reason of other interrupts.
	 */
	static final String INPUT_REQUIRED_REASON = "input_required";

	private static final char SEPARATOR = '#';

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
	 * Create the id of a message of the given run, from which the run is found when the
	 * client sends it back.
	 * @param runId the id of the run
	 * @param id a unique id
	 * @return the message id
	 */
	static String messageId(String runId, String id) {
		return runId + SEPARATOR + id.replace(SEPARATOR, '_');
	}

	/**
	 * Return the id of the run interrupted by the given interrupt, or of the run of the
	 * given message, or {@code null} if the id was not created by this class.
	 * @param interruptId the interrupt or message id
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
	 * Return the default interrupt for the given payload of an
	 * {@link org.springframework.ai.agent.InteractionRequiredException}.
	 * @param id the id of the interrupt
	 * @param payload the payload
	 * @return the interrupt
	 */
	static Interrupt of(String id, @Nullable Object payload) {
		if (payload instanceof Interrupt interrupt) {
			return withId(interrupt, id);
		}
		if (payload instanceof String message) {
			return new Interrupt(id, INPUT_REQUIRED_REASON, message);
		}
		return new Interrupt(id, INPUT_REQUIRED_REASON, null, null, null, null, payload);
	}

	/**
	 * Return the interrupts of the given payload of a {@code RunInterruptedEvent}: the
	 * interrupt set by an {@link AgUiAgent}, or else a default interrupt.
	 * @param runId the interrupted run
	 * @param payload the payload
	 * @return the interrupts
	 */
	static List<Interrupt> of(RunIdentification runId, @Nullable Object payload) {
		if (payload instanceof Interrupt interrupt) {
			return List.of(interrupt);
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
