package com.gathin.leantv.remote;

import org.junit.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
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

    /**
     * A fake TV that answers the handshake, opens the shell and echoes the done marker after every line,
     * recording each line the phone sends down the shell. What a shell would do with the line (including
     * rejecting it as a syntax error, so the marker never comes) is the client's problem to avoid.
     */
    private static final class FakeTv {
        final List<String> lines = Collections.synchronizedList(new ArrayList<>());
        final Thread thread;
        final int port;

        FakeTv() throws Exception {
            ServerSocket server = new ServerSocket(0);
            port = server.getLocalPort();
            thread = new Thread(() -> {
                try (server; Socket socket = server.accept()) {
                    InputStream in = socket.getInputStream();
                    OutputStream out = socket.getOutputStream();
                    AdbMessage.read(in);            // the phone's CNXN
                    new AdbMessage(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD,
                            "device::leantv\0").write(out);
                    int local = 0;
                    AdbMessage message;
                    while ((message = AdbMessage.read(in)) != null) {
                        if (message.command == AdbMessage.OPEN) {
                            local = message.arg0;
                            new AdbMessage(AdbMessage.OKAY, 0, local, (byte[]) null).write(out);
                        } else if (message.command == AdbMessage.WRTE) {
                            lines.add(new String(message.data, StandardCharsets.UTF_8));
                            new AdbMessage(AdbMessage.WRTE, local, message.arg0,
                                    "__leantv_done__\n").write(out);
                        }
                    }
                } catch (Exception ignored) {
                    // The client side reports what went wrong.
                }
            });
            thread.start();
        }
    }

    /** Several presses in one command must reach the shell as one valid line: no empty command between separators. */
    @Test
    public void severalKeyPressesAreOneShellLineTheShellAccepts() throws Exception {
        FakeTv tv = new FakeTv();
        AdbClient client = AdbClient.connect("127.0.0.1", tv.port, AdbKeys.generate(), 5000);
        client.keys(4, 4, 4);
        client.close();
        tv.thread.join(5000);
        assertEquals(Collections.singletonList(
                "input keyevent 4; input keyevent 4; input keyevent 4; echo __leantv_done__\n"), tv.lines);
    }

    /** No presses at all sends nothing, rather than a line that is only a separator and the marker echo. */
    @Test
    public void noKeyPressesSendNothing() throws Exception {
        FakeTv tv = new FakeTv();
        AdbClient client = AdbClient.connect("127.0.0.1", tv.port, AdbKeys.generate(), 5000);
        client.keys();
        client.key(4);
        client.close();
        tv.thread.join(5000);
        assertEquals(Collections.singletonList("input keyevent 4; echo __leantv_done__\n"), tv.lines);
    }
}
