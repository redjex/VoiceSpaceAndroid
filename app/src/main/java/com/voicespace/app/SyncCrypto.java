package com.voicespace.app;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

/** Pure Java RSA-2048-OAEP-SHA256 + AES-256-GCM dual-key envelope encryption. */
final class SyncCrypto {
    private static final String RSA_TRANSFORMATION = "RSA/ECB/OAEPPadding";
    private static final OAEPParameterSpec OAEP_SHA256 = new OAEPParameterSpec(
            "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
    private static final SecureRandom RANDOM = new SecureRandom();

    static final class Envelope {
        final String iv, ciphertext, wrappedKeyClient, wrappedKeyServer;
        Envelope(String iv, String ciphertext, String wrappedKeyClient, String wrappedKeyServer) {
            this.iv = iv; this.ciphertext = ciphertext;
            this.wrappedKeyClient = wrappedKeyClient; this.wrappedKeyServer = wrappedKeyServer;
        }
    }

    private SyncCrypto() { }

    static KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048, RANDOM);
        return generator.generateKeyPair();
    }

    static String toPublicPem(PublicKey key) {
        String encoded = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(key.getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + encoded + "\n-----END PUBLIC KEY-----\n";
    }

    static PublicKey parsePublicPem(String pem) throws Exception {
        String trimmed = pem == null ? "" : pem.trim();
        if (!trimmed.startsWith("-----BEGIN PUBLIC KEY-----") || !trimmed.endsWith("-----END PUBLIC KEY-----")) {
            throw new IllegalArgumentException("Invalid public key PEM");
        }
        String body = trimmed.replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        byte[] der = Base64.getDecoder().decode(body);
        PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        if (!(key instanceof java.security.interfaces.RSAPublicKey)
                || ((java.security.interfaces.RSAPublicKey) key).getModulus().bitLength() != 2048) {
            throw new IllegalArgumentException("RSA-2048 public key required");
        }
        return key;
    }

    static PrivateKey parsePrivateDer(byte[] der) throws Exception {
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
    }

    static String keyId(PublicKey key) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getEncoded());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    static Envelope encrypt(byte[] plaintext, String userId, String chatId,
            PublicKey clientPublic, PublicKey serverPublic) throws Exception {
        byte[] dek = new byte[32];
        byte[] iv = new byte[12];
        byte[] serverPayload = new byte[64];
        RANDOM.nextBytes(dek);
        RANDOM.nextBytes(iv);
        try {
            Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
            aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(dek, "AES"), new GCMParameterSpec(128, iv));
            aes.updateAAD((userId + ":" + chatId).getBytes(StandardCharsets.UTF_8));
            byte[] ciphertext = aes.doFinal(plaintext);
            byte[] wrappedClient = wrap(dek, clientPublic);
            byte[] userHash = MessageDigest.getInstance("SHA-256").digest(userId.getBytes(StandardCharsets.UTF_8));
            System.arraycopy(dek, 0, serverPayload, 0, 32);
            System.arraycopy(userHash, 0, serverPayload, 32, 32);
            byte[] wrappedServer = wrap(serverPayload, serverPublic);
            Base64.Encoder b64 = Base64.getEncoder();
            return new Envelope(
                    b64.encodeToString(iv),
                    b64.encodeToString(ciphertext),
                    b64.encodeToString(wrappedClient),
                    b64.encodeToString(wrappedServer));
        } finally {
            Arrays.fill(dek, (byte) 0);
            Arrays.fill(serverPayload, (byte) 0);
        }
    }

    static byte[] decrypt(Envelope envelope, String userId, String chatId, PrivateKey clientPrivate) throws Exception {
        Base64.Decoder b64 = Base64.getDecoder();
        byte[] dek = unwrap(b64.decode(envelope.wrappedKeyClient), clientPrivate);
        try {
            byte[] iv = b64.decode(envelope.iv);
            if (iv.length != 12) throw new IllegalArgumentException("Invalid IV length");
            byte[] ciphertext = b64.decode(envelope.ciphertext);
            Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
            aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(dek, "AES"), new GCMParameterSpec(128, iv));
            aes.updateAAD((userId + ":" + chatId).getBytes(StandardCharsets.UTF_8));
            return aes.doFinal(ciphertext);
        } finally {
            Arrays.fill(dek, (byte) 0);
        }
    }

    static byte[] unwrapServerDek(String wrappedServer, String userId, PrivateKey serverPrivate) throws Exception {
        Cipher rsa = Cipher.getInstance(RSA_TRANSFORMATION);
        rsa.init(Cipher.DECRYPT_MODE, serverPrivate, OAEP_SHA256);
        byte[] payload = rsa.doFinal(Base64.getDecoder().decode(wrappedServer));
        try {
            if (payload.length != 64) throw new IllegalArgumentException("Invalid server payload");
            byte[] expected = MessageDigest.getInstance("SHA-256").digest(userId.getBytes(StandardCharsets.UTF_8));
            byte[] actual = Arrays.copyOfRange(payload, 32, 64);
            if (!MessageDigest.isEqual(actual, expected)) throw new IllegalArgumentException("User mismatch");
            return Arrays.copyOfRange(payload, 0, 32);
        } finally {
            Arrays.fill(payload, (byte) 0);
        }
    }

    private static byte[] wrap(byte[] data, PublicKey key) throws Exception {
        Cipher rsa = Cipher.getInstance(RSA_TRANSFORMATION);
        rsa.init(Cipher.ENCRYPT_MODE, key, OAEP_SHA256);
        return rsa.doFinal(data);
    }

    private static byte[] unwrap(byte[] wrapped, PrivateKey key) throws Exception {
        Cipher rsa = Cipher.getInstance(RSA_TRANSFORMATION);
        rsa.init(Cipher.DECRYPT_MODE, key, OAEP_SHA256);
        byte[] dek = rsa.doFinal(wrapped);
        if (dek.length != 32) {
            Arrays.fill(dek, (byte) 0);
            throw new IllegalArgumentException("Invalid DEK length");
        }
        return dek;
    }
}
