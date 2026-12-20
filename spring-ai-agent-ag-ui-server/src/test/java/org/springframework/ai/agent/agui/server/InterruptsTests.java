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

import java.util.Map;

import com.agui.community.core.interrupt.Interrupt;
import org.junit.jupiter.api.Test;

import org.springframework.ai.agent.RunIdentification;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link Interrupts}.
 *
 * @author Pascal Wilbrink
 */
class InterruptsTests {

	private static final RunIdentification RUN_ID = new RunIdentification("thread", "run#1");

	@Test
	void interruptIdIdentifiesTheRun() {
		String id = Interrupts.id(RUN_ID);

		assertThat(Interrupts.runId(id)).isEqualTo("run#1");
	}

	@Test
	void messageIdIdentifiesTheRun() {
		String id = Interrupts.messageId("run#1", "message#1");

		assertThat(id).isEqualTo("run#1#message_1");
		assertThat(Interrupts.runId(id)).isEqualTo("run#1");
	}

	@Test
	void unknownInterruptIdIdentifiesNothing() {
		assertThat(Interrupts.runId("unknown")).isNull();
		assertThat(Interrupts.runId(null)).isNull();
	}

	@Test
	void defaultInterrupts() {
		assertThat(Interrupts.of("id", "Sure?")).isEqualTo(new Interrupt("id", "input_required", "Sure?"));
		assertThat(Interrupts.of("id", Map.of("amount", 3)))
			.isEqualTo(new Interrupt("id", "input_required", null, null, null, null, Map.of("amount", 3)));
		assertThat(Interrupts.of("id", new Interrupt("other", "custom", "Hi")))
			.isEqualTo(new Interrupt("id", "custom", "Hi"));
	}

	@Test
	void interruptsOfARunInterruptedEventPayload() {
		Interrupt custom = new Interrupt("a", "custom", "A");

		assertThat(Interrupts.of(RUN_ID, custom)).containsExactly(custom);
		assertThat(Interrupts.of(RUN_ID, "Sure?")).singleElement()
			.satisfies(interrupt -> assertThat(Interrupts.runId(interrupt.id())).isEqualTo("run#1"));
	}

}
