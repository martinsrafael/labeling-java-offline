package com.boarshead.live.kernel.sync;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;

public final class Verifier {

    private static final int ED25519_SIGNATURE_LENGTH = 64;
    private static final String KEY_RESOURCE = "/station-kernel/keys/ed25519-public-key.pem";

    private final PublicKey trustedKey;

    public Verifier(PublicKey trustedKey) {
        this.trustedKey = trustedKey;
    }

    public static Verifier embedded() {
        try (InputStream in = Verifier.class.getResourceAsStream(KEY_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing resource " + KEY_RESOURCE);
            }
            String pem = new String(in.readAllBytes(), StandardCharsets.US_ASCII)
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s", "");
            PublicKey key = KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem)));
            return new Verifier(key);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public void verify(byte[] body, String expectedSha256, String signatureBase64) throws VerificationException {
        byte[] digest = sha256(body);
        String computed = HexFormat.of().formatHex(digest);
        if (expectedSha256 == null || expectedSha256.isEmpty()) {
            throw new VerificationException("missing expected sha256 in manifest entry");
        }
        if (!computed.equalsIgnoreCase(expectedSha256)) {
            throw new VerificationException("sha256 mismatch");
        }
        if (signatureBase64 == null || signatureBase64.isEmpty()) {
            throw new VerificationException("missing signature in manifest entry");
        }
        byte[] signature;
        try {
            signature = Base64.getDecoder().decode(signatureBase64);
        } catch (IllegalArgumentException e) {
            throw new VerificationException("signature is not valid base64", e);
        }
        if (signature.length != ED25519_SIGNATURE_LENGTH) {
            throw new VerificationException("signature invalid");
        }
        boolean valid;
        try {
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(trustedKey);
            verifier.update(digest);
            valid = verifyOrFalse(verifier, signature);
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new VerificationException("signature verification threw: " + e.getMessage(), e);
        }
        if (!valid) {
            throw new VerificationException("signature invalid");
        }
    }

    // Java throws "Invalid point" for a malformed R where other stacks just answer false.
    private static boolean verifyOrFalse(Signature verifier, byte[] signature) {
        try {
            return verifier.verify(signature);
        } catch (SignatureException e) {
            return false;
        }
    }

    private static byte[] sha256(byte[] body) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
