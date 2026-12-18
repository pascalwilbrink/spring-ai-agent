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

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Supplier;

import com.agui.community.core.event.Event;
import io.spring.streamsource.AbstractSource;
import io.spring.streamsource.Source;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.agent.AgentEvent;
import org.springframework.ai.agent.AgentRun;

/**
 * A {@link Source} of the AG-UI events of a run, started on the first receive, so on the
 * thread consuming the events, and closed with this source, which cancels it if it is
 * still running.
 * <p>
 * A failure to start the run, or of the run, ends the events with a {@code RUN_ERROR}
 * event, while an interruption of the consuming thread, typically by the cancellation of
 * the subscription to the events, is thrown.
 *
 * @author Pascal Wilbrink
 */
final class AgUiEventSource extends AbstractSource<Event> {

	private final Supplier<AgentRun<?>> runStarter;

	private final AgUiEventTranslator translator;

	private final Deque<Event> pending = new ArrayDeque<>();

	private volatile @Nullable AgentRun<?> run;

	private @Nullable Source<AgentEvent> events;

	private boolean finished;

	AgUiEventSource(Supplier<AgentRun<?>> runStarter, AgUiEventTranslator translator) {
		this.runStarter = runStarter;
		this.translator = translator;
	}

	@Override
	protected @Nullable Event receiveItem() throws InterruptedException {
		while (this.pending.isEmpty()) {
			if (this.finished) {
				return null;
			}
			try {
				Source<AgentEvent> events = events();
				if (events.receiveNext()) {
					this.pending.addAll(this.translator.translate(events.next()));
				}
				else {
					this.pending.addAll(this.translator.complete());
					this.finished = true;
				}
			}
			catch (IOException | RuntimeException ex) {
				// Thrown after the RunFailedEvent of a failed run, if any
				logger.warn("AG-UI run failed", ex);
				this.pending.addAll(this.translator.fail(ex));
				this.finished = true;
			}
		}
		return this.pending.poll();
	}

	private Source<AgentEvent> events() {
		Source<AgentEvent> events = this.events;
		if (events == null) {
			AgentRun<?> run = this.runStarter.get();
			this.run = run;
			events = run.events();
			this.events = events;
		}
		return events;
	}

	@Override
	protected void handleClose(@Nullable Throwable ex) {
		AgentRun<?> run = this.run;
		if (run != null) {
			run.close();
		}
	}

}
