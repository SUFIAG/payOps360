package com.payops.connector.adapter.output.bridge;

import com.payops.connector.application.port.output.SecretVault;
import com.payops.identity.application.port.output.SecretCipher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Encrypts connection secrets with the platform's AES-GCM data key (identity module's cipher). */
@Component
@RequiredArgsConstructor
class SecretVaultAdapter implements SecretVault {

    private final SecretCipher cipher;

    @Override
    public String encrypt(String plaintext) {
        return cipher.encrypt(plaintext);
    }

    @Override
    public String decrypt(String ciphertext) {
        return cipher.decrypt(ciphertext);
    }
}
