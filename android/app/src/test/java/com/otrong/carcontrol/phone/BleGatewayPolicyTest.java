package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class BleGatewayPolicyTest {
    private static final byte[] ENABLE = {1, 0};
    private static final byte[] DISABLE = {0, 0};

    @Test public void bondedCccWriteEnablesAndUnbondedIsRejected() {
        assertTrue(BleGatewayPolicy.descriptorWrite(true, false, true, 0, ENABLE, true));
        assertTrue(BleGatewayPolicy.enablesNotifications(ENABLE));
        assertTrue(BleGatewayPolicy.descriptorWrite(true, false, true, 0, DISABLE, true));
        assertFalse(BleGatewayPolicy.enablesNotifications(DISABLE));
        assertFalse(BleGatewayPolicy.descriptorWrite(true, false, true, 0, ENABLE, false));
        assertFalse(BleGatewayPolicy.descriptorWrite(false, false, true, 0, ENABLE, true));
        assertFalse(BleGatewayPolicy.descriptorWrite(true, true, true, 0, ENABLE, true));
        assertFalse(BleGatewayPolicy.descriptorWrite(true, false, false, 0, ENABLE, true));
        assertFalse(BleGatewayPolicy.descriptorWrite(true, false, true, 0, new byte[]{1}, true));
    }

    @Test public void encryptedPipeRequiresBondAndNotificationSession() {
        assertTrue(BleGatewayPolicy.pipeWrite(true, true, false, true, 0, true));
        assertFalse(BleGatewayPolicy.pipeWrite(true, true, false, true, 0, false));
        assertFalse(BleGatewayPolicy.pipeWrite(false, true, false, true, 0, true));
        assertFalse(BleGatewayPolicy.pipeWrite(true, false, false, true, 0, true));
        assertFalse(BleGatewayPolicy.pipeWrite(true, true, true, true, 0, true));
        assertFalse(BleGatewayPolicy.pipeWrite(true, true, false, false, 0, true));
        assertFalse(BleGatewayPolicy.pipeWrite(true, true, false, true, 1, true));
    }

    @Test public void notifyTargetMustMatchCurrentPeerAndBond() {
        assertTrue(BleGatewayPolicy.notifyTarget(true, true));
        assertFalse(BleGatewayPolicy.notifyTarget(true, false));
        assertFalse(BleGatewayPolicy.notifyTarget(false, true));
    }

    @Test public void twoConnectedPeersKeepIndependentRepliesAndRejectUnbonded() {
        BleFrames phone = new BleFrames();
        BleFrames watch = new BleFrames();
        List<String> phoneReplies = new ArrayList<>();
        List<String> watchReplies = new ArrayList<>();
        String phoneCommand = "{\"id\":\"phone\",\"action\":\"REFRESH\"}";
        String watchCommand = "{\"id\":\"watch\",\"action\":\"TEST\",\"nonce\":\"n\",\"timestamp\":1,\"hmac\":\"00\"}";
        for (byte b : (phoneCommand + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            String done = phone.append(new byte[]{b}, true, 0);
            if (done != null) phoneReplies.add(done);
        }
        for (byte b : (watchCommand + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            String done = watch.append(new byte[]{b}, true, 0);
            if (done != null) watchReplies.add(done);
        }
        assertEquals(List.of(phoneCommand), phoneReplies);
        assertEquals(List.of(watchCommand), watchReplies);

        phone.enqueue("{\"id\":\"p\",\"status\":\"dispatched\"}");
        watch.enqueue("{\"id\":\"w\",\"status\":\"rejected\"}");
        String phoneReply = drain(phone.queue);
        String watchReply = drain(watch.queue);
        assertTrue(phoneReply.contains("\"id\":\"p\""));
        assertTrue(watchReply.contains("\"id\":\"w\""));
        assertFalse(phoneReply.contains("\"id\":\"w\""));
        assertFalse(watchReply.contains("\"id\":\"p\""));

        BleFrames unbonded = new BleFrames();
        try {
            unbonded.append(watchCommand.getBytes(java.nio.charset.StandardCharsets.UTF_8), false, 0);
            throw new AssertionError("unbonded peer must be rejected");
        } catch (IllegalArgumentException expected) {
            assertEquals(0, unbonded.queue.size());
        }
    }

    private static String drain(Queue<byte[]> queue) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (byte[] chunk : queue) out.write(chunk, 0, chunk.length);
        return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }
}
