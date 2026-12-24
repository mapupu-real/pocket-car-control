package com.otrong.carcontrol.phone;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class BleFrames {
    private final ByteArrayOutputStream input=new ByteArrayOutputStream();
    private long start;
    final Queue<byte[]> queue=new ArrayDeque<>();
    boolean sending;
    String sentId;
    private final Map<byte[],String> ends = new IdentityHashMap<>();
    static void trace(String id, String stage) {
        if (id != null && id.matches("[a-fA-F0-9-]{36}"))
            android.util.Log.d("BleStage", stage + " id=" + id);
    }
    byte[] nextChunk() {
        byte[] bytes = queue.remove();
        sentId = ends.remove(bytes);
        return bytes;
    }
    String append(byte[] bytes,boolean bonded,long now) {
        if (input.size()==0) start=now;
        if (!bonded || bytes==null || bytes.length==0 || now-start>3000 || input.size()+bytes.length>1024)
            throw new IllegalArgumentException();
        for (int i=0;i<bytes.length;i++) {
            if (bytes[i]==10) {
                if (i!=bytes.length-1) throw new IllegalArgumentException();
                String text=new String(input.toByteArray(), StandardCharsets.UTF_8);
                input.reset(); return text;
            }
            input.write(bytes[i]);
        }
        return null;
    }
    void enqueue(String json) { enqueue(json, ""); }
    void enqueue(String json, String id) {
        byte[] data=(json+"\n").getBytes(StandardCharsets.UTF_8);
        if (data.length>2048 || queue.size()>128) return;
        for (int i=0;i<data.length;i+=20) {
            byte[] chunk = Arrays.copyOfRange(data,i,Math.min(i+20,data.length));
            queue.add(chunk);
            if (i+20 >= data.length) ends.put(chunk, id);
        }
    }
}
