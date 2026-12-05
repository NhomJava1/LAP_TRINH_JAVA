package com.octapoint.core.evidence;

public interface SealEncryptionProvider {

    EncryptedEnvelope encrypt(String tenantId, String bundleId, String sealPolicyId, byte[] plaintext);

    byte[] decrypt(String tenantId, String bundleId, String sealPolicyId, String ivBase64, byte[] ciphertext);

    record EncryptedEnvelope(
            String algorithm,
            String mode,
            String ivBase64,
            byte[] ciphertext,
            int keyVersion) {
    }
}
