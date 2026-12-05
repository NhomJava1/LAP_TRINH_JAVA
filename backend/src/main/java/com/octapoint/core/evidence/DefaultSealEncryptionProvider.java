package com.octapoint.core.evidence;

import com.octapoint.core.shared.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

@Component
public class DefaultSealEncryptionProvider implements SealEncryptionProvider {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_BYTES = 12;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final byte[] masterKeyBytes;
    private final String sealKeyServerUrl;
    private final String sealPackageId;

    public DefaultSealEncryptionProvider(
            @Value("${app.seal.master-key:}") String sealMasterKey,
            @Value("${app.security.api-key-master-key}") String fallbackMasterKey,
            @Value("${app.seal.key-server-url:}") String sealKeyServerUrl,
            @Value("${app.seal.package-id:}") String sealPackageId) {
        String raw = (sealMasterKey != null && !sealMasterKey.isBlank()) ? sealMasterKey : fallbackMasterKey;
        try {
            this.masterKeyBytes = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
        this.sealKeyServerUrl = sealKeyServerUrl != null ? sealKeyServerUrl.trim() : "";
        this.sealPackageId = sealPackageId != null ? sealPackageId.trim() : "";
    }

    @Override
    public EncryptedEnvelope encrypt(String tenantId, String bundleId, String sealPolicyId, byte[] plaintext) {
        try {
            byte[] iv = new byte[IV_BYTES];
            SECURE_RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, deriveScopedKey(tenantId, sealPolicyId), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aadBytes(tenantId, bundleId, sealPolicyId));
            byte[] ciphertext = cipher.doFinal(plaintext);
            String mode = (!sealKeyServerUrl.isBlank() && !sealPackageId.isBlank())
                    ? "SEAL_THRESHOLD" : "AES_256_GCM_ENVELOPE";
            return new EncryptedEnvelope("AES-256-GCM", mode, Base64.getEncoder().encodeToString(iv), ciphertext, 1);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR.value(), "EVIDENCE_ENCRYPTION_FAILED",
                    "Failed to encrypt audit evidence bundle");
        }
    }

    @Override
    public byte[] decrypt(String tenantId, String bundleId, String sealPolicyId, String ivBase64, byte[] ciphertext) {
        try {
            byte[] iv = Base64.getDecoder().decode(ivBase64);
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, deriveScopedKey(tenantId, sealPolicyId), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aadBytes(tenantId, bundleId, sealPolicyId));
            return cipher.doFinal(ciphertext);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY.value(), "EVIDENCE_DECRYPTION_FAILED",
                    "Failed to decrypt or authenticate audit evidence bundle");
        }
    }

    private SecretKey deriveScopedKey(String tenantId, String sealPolicyId) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(masterKeyBytes);
        digest.update("|".getBytes(StandardCharsets.UTF_8));
        digest.update((tenantId != null ? tenantId : "GLOBAL").getBytes(StandardCharsets.UTF_8));
        digest.update("|".getBytes(StandardCharsets.UTF_8));
        digest.update((sealPolicyId != null ? sealPolicyId : "default").getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(digest.digest(), "AES");
    }

    private byte[] aadBytes(String tenantId, String bundleId, String sealPolicyId) {
        String aad = (tenantId != null ? tenantId : "GLOBAL") + "|" + bundleId + "|"
                + (sealPolicyId != null ? sealPolicyId : "default");
        return aad.getBytes(StandardCharsets.UTF_8);
    }
}
