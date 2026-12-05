package com.voicespace.app;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import static org.junit.Assert.*;

public class SyncCryptoTest {
    @Test public void encryptsAndDecryptsWithDualRsa2048Keys() throws Exception {
        KeyPair client = SyncCrypto.generateKeyPair();
        KeyPair server = SyncCrypto.generateKeyPair();
        String pem = SyncCrypto.toPublicPem(server.getPublic());
        PublicKey parsedServer = SyncCrypto.parsePublicPem(pem);
        assertEquals(SyncCrypto.keyId(server.getPublic()), SyncCrypto.keyId(parsedServer));

        byte[] plain = "{\"id\":\"123\",\"text\":\"Привет мир\"}".getBytes(StandardCharsets.UTF_8);
        SyncCrypto.Envelope env = SyncCrypto.encrypt(plain, "user-1", "chat-1", client.getPublic(), parsedServer);

        assertFalse(env.ciphertext.contains("Привет"));
        assertArrayEquals(plain, SyncCrypto.decrypt(env, "user-1", "chat-1", client.getPrivate()));

        // Server key unwraps DEK only when bound userId matches (prevents confused-deputy oracle)
        byte[] serverDek = SyncCrypto.unwrapServerDek(env.wrappedKeyServer, "user-1", server.getPrivate());
        assertEquals(32, serverDek.length);
        try {
            SyncCrypto.unwrapServerDek(env.wrappedKeyServer, "attacker", server.getPrivate());
            fail("Expected userId mismatch on server unwrap");
        } catch (IllegalArgumentException expected) { }
    }

    @Test public void rejectsTamperedAadOrWrongKey() throws Exception {
        KeyPair client = SyncCrypto.generateKeyPair();
        KeyPair attacker = SyncCrypto.generateKeyPair();
        KeyPair server = SyncCrypto.generateKeyPair();
        byte[] plain = "secret".getBytes(StandardCharsets.UTF_8);
        SyncCrypto.Envelope env = SyncCrypto.encrypt(plain, "alice", "chat-1", client.getPublic(), server.getPublic());

        try {
            SyncCrypto.decrypt(env, "bob", "chat-1", client.getPrivate());
            fail("Expected AAD mismatch failure");
        } catch (Exception expected) { }

        try {
            SyncCrypto.decrypt(env, "alice", "chat-2", client.getPrivate());
            fail("Expected chat ID mismatch failure");
        } catch (Exception expected) { }

        try {
            SyncCrypto.decrypt(env, "alice", "chat-1", attacker.getPrivate());
            fail("Expected wrong private key failure");
        } catch (Exception expected) { }
    }

    @Test public void rejectsWeakRsa1024Key() throws Exception {
        KeyPairGenerator weak = KeyPairGenerator.getInstance("RSA");
        weak.initialize(1024);
        String weakPem = SyncCrypto.toPublicPem(weak.generateKeyPair().getPublic());
        try {
            SyncCrypto.parsePublicPem(weakPem);
            fail("Expected RSA-1024 rejection");
        } catch (IllegalArgumentException expected) { }
    }
}
