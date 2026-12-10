package com.payops.kyc.adapter.output.bridge;

import com.payops.identity.application.port.output.SecretCipher;
import com.payops.kyc.application.port.output.KycSecretVault;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Encrypts the KYC webhook secret with the platform's AES-GCM data key. */
@Component
@RequiredArgsConstructor
class KycSecretVaultAdapter implements KycSecretVault {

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
