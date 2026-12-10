package com.payops.connector.application.port.output;

/** Encryption of connection secrets at rest. */
public interface SecretVault {

    String encrypt(String plaintext);

    String decrypt(String ciphertext);
}
