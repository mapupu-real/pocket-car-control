package com.otrong.carcontrol.phone;
import org.junit.Test;
import static org.junit.Assert.*;
public class BleFramesTest {
    @Test public void encryptedButNotBondedFails() {
        try { new BleFrames().append(new byte[]{10},false,0); fail(); } catch (IllegalArgumentException expected) { }
    }
    @Test public void fragmentedUnicode() {
        BleFrames f=new BleFrames(); String text="{\"reason\":\"高风险拒绝，测试分包\"}";
        f.enqueue(text);
        while(f.queue.size()>1) assertNull(f.append(f.queue.remove(),true,0));
        assertEquals(text,f.append(f.queue.remove(),true,1));
    }
    @Test(expected=IllegalArgumentException.class) public void stale() {
        BleFrames f=new BleFrames(); f.append(new byte[]{91},true,0); f.append(new byte[]{93,10},true,3001);
    }
    @org.junit.Test public void receiptBoundaries() {
        BleFrames f = new BleFrames();
        f.enqueue("x".repeat(20), "a"); f.enqueue("test", "b");
        f.nextChunk(); org.junit.Assert.assertNull(f.sentId);
        f.nextChunk(); org.junit.Assert.assertEquals("a", f.sentId);
        f.nextChunk(); org.junit.Assert.assertEquals("b", f.sentId);
    }
}
