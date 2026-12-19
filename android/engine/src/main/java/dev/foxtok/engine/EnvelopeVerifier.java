package dev.foxtok.engine;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;

/** Verifies exact UTF-8 bytes, before any JSON parsing or use of payload fields. */
public final class EnvelopeVerifier {
    private final Map<String, String> keys;
    public EnvelopeVerifier(Map<String, String> keys) { this.keys = java.util.Collections.unmodifiableMap(new java.util.HashMap<>(keys)); }
    public byte[] verify(String keyId, String payload, String signature) throws Exception {
        if (!keys.containsKey(keyId) || payload == null || payload.length() > 90000 || signature == null || signature.length() > 256) throw new SecurityException("Invalid envelope");
        byte[] bytes = Base64.getDecoder().decode(payload);
        if (bytes.length > 65536 || !Base64.getEncoder().encodeToString(bytes).equals(payload)) throw new SecurityException("Invalid payload encoding");
        var key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(keys.get(keyId))));
        var verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(key); verifier.update(bytes);
        if (!verifier.verify(Base64.getDecoder().decode(signature))) throw new SecurityException("Invalid signature");
        // Fail on malformed UTF-8, rather than silently replacing characters.
        StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes));
        return bytes;
    }
}
