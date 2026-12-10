package com.payops.intelligence.application.port.output;

/**
 * Seals copilot answers so that a later request can prove an "assistant" turn in its
 * history really came from this server, for this user, and was not written by the browser.
 */
public interface ConversationSealPort {

    String seal(long organizationId, long userId, String content);

    boolean verify(long organizationId, long userId, String content, String seal);
}
