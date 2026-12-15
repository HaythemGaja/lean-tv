package com.gathin.leantv.remote;

import org.junit.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;

import static org.junit.Assert.assertNotNull;

/** The handshake waits on a person tapping Allow on the TV, which takes longer than a socket timeout. */
public class AdbClientTest {

    @Test
    public void aSlowAllowTapDoesNotKillTheHandshake() throws Exception {
        AdbKeys keys = AdbKeys.generate();
        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            Thread tv = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    InputStream in = socket.getInputStream();
                    OutputStream out = socket.getOutputStream();
                    AdbMessage.read(in);            // the phone's CNXN
                    Thread.sleep(1500);             // the owner finds the remote and taps Allow
                    new AdbMessage(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD,
                            "device::leantv\\0").write(out);
                    Thread.sleep(500);
                } catch (Exception ignored) {
                    // The client side reports what went wrong.
                }
            });
            tv.start();
            // A 300 ms timeout: any read that waits for the tap idle-times-out several times over.
            AdbClient client = AdbClient.connect("127.0.0.1", port, keys, 300);
            assertNotNull(client);
            client.close();
            tv.join(5000);
        }
    }
}
