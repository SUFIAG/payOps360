package com.payops.intelligence.application.port.input;

import com.payops.shared.application.Actor;

import java.time.Instant;
import java.util.List;

/**
 * Conversational operations copilot grounded in live, tenant-scoped data.
 */
public interface CopilotUseCase {

    CopilotReply ask(Actor actor, String question, List<Turn> history);

    /** One earlier turn. Assistant turns must carry the seal the server returned with that answer. */
    record Turn(String role, String content, String seal) {
        public Turn(String role, String content) {
            this(role, content, null);
        }
    }

    /** {@code seal} proves the answer came from this server; the browser sends it back with the turn. */
    record CopilotReply(String answer, List<String> toolsUsed, List<String> suggestions, String engine,
                        Instant generatedAt, String seal) {
        public CopilotReply(String answer, List<String> toolsUsed, List<String> suggestions, String engine,
                            Instant generatedAt) {
            this(answer, toolsUsed, suggestions, engine, generatedAt, null);
        }

        public CopilotReply sealed(String value) {
            return new CopilotReply(answer, toolsUsed, suggestions, engine, generatedAt, value);
        }
    }
}
