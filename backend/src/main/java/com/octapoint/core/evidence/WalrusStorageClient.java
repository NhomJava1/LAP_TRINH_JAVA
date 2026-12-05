package com.octapoint.core.evidence;

import java.util.Optional;

public interface WalrusStorageClient {

    boolean isEnabled();

    Optional<String> uploadBlob(byte[] ciphertext, int epochs);

    Optional<byte[]> downloadBlob(String blobId);
}
