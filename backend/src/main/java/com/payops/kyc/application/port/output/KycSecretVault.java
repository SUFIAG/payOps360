package com.payops.kyc.application.port.output;

public interface KycSecretVault {

    String encrypt(String plaintext);

    String decrypt(String ciphertext);
}
