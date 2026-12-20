package com.example.multicamcontroller;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

final class DjiRProtocol {
    static final int ACTION_4_DEVICE_ID = 0xFF33;
    static final int CMD_CONNECTION = 0x19;
    static final int CMD_SET_COMMON = 0x00;
    static final int CMD_SET_STATUS = 0x1D;
    static final int CMD_STATUS_SUBSCRIBE = 0x05;
    static final int CMD_STATUS_PUSH = 0x02;
    static final int CMD_SLEEP = 0x1A;

    private DjiRProtocol() { }

    static byte[] connectionRequest(byte[] identity, int verifyMode, int verifyCode, int sequence) {
        byte[] payload = new byte[33];
        putIntLe(payload, 0, 0); // Generic controller device id.
        payload[4] = 6;
        System.arraycopy(identity, 0, payload, 5, Math.min(6, identity.length));
        putIntLe(payload, 21, 0); // Firmware version: no update prompt.
        payload[25] = 0;
        payload[26] = (byte) verifyMode;
        putShortLe(payload, 27, verifyCode);
        return frame(CMD_SET_COMMON, CMD_CONNECTION, payload, sequence, 1, false);
    }

    static byte[] connectionResponse(byte[] incoming, int cameraNumber) {
        byte[] frame = extractFrame(incoming);
        byte[] payload = new byte[9];
        int incomingPayload = 14;
        System.arraycopy(frame, incomingPayload, payload, 0, 4);
        payload[4] = 0;
        putIntLe(payload, 5, cameraNumber);
        int sequence = (frame[8] & 0xFF) | ((frame[9] & 0xFF) << 8);
        return frame(CMD_SET_COMMON, CMD_CONNECTION, payload, sequence, 1, true);
    }

    static byte[] statusSubscription(int sequence) {
        byte[] payload = new byte[6];
        payload[0] = 3;
        payload[1] = 20;
        return frame(CMD_SET_STATUS, CMD_STATUS_SUBSCRIBE, payload, sequence, 1, false);
    }

    static byte[] sleep(int sequence) {
        return frame(CMD_SET_COMMON, CMD_SLEEP, new byte[]{0x03}, sequence, 1, false);
    }

    static int[] connectionRequestInfo(byte[] frame) {
        if (frame.length < 51 || (frame[12] & 0xFF) != CMD_SET_COMMON || (frame[13] & 0xFF) != CMD_CONNECTION) return null;
        int payload = 14;
        if ((frame[payload + 26] & 0xFF) != 2) return null;
        int result = (frame[payload + 27] & 0xFF) | ((frame[payload + 28] & 0xFF) << 8);
        int cameraId = readIntLe(frame, payload);
        return new int[]{cameraId, result};
    }

    static boolean isStatusPush(byte[] frame) {
        return frame.length >= 16
                && (frame[12] & 0xFF) == CMD_SET_STATUS
                && (frame[13] & 0xFF) == CMD_STATUS_PUSH;
    }

    static List<byte[]> appendAndExtract(ByteArrayOutputStream pending, byte[] chunk) {
        pending.write(chunk, 0, chunk.length);
        byte[] data = pending.toByteArray();
        List<byte[]> frames = new ArrayList<>();
        int cursor = 0;
        while (data.length - cursor >= 3) {
            if ((data[cursor] & 0xFF) != 0xAA) { cursor++; continue; }
            int length = (data[cursor + 1] & 0xFF) | ((data[cursor + 2] & 0x03) << 8);
            if (length < 16 || length > 1023) { cursor++; continue; }
            if (data.length - cursor < length) break;
            byte[] frame = new byte[length];
            System.arraycopy(data, cursor, frame, 0, length);
            frames.add(frame);
            cursor += length;
        }
        pending.reset();
        if (cursor < data.length) pending.write(data, cursor, data.length - cursor);
        return frames;
    }

    private static byte[] extractFrame(byte[] frame) {
        return frame;
    }

    private static byte[] frame(int cmdSet, int cmdId, byte[] payload, int sequence, int ackType, boolean response) {
        int length = 18 + payload.length;
        byte[] out = new byte[length];
        out[0] = (byte) 0xAA;
        putShortLe(out, 1, length);
        out[3] = (byte) (ackType | (response ? 0x20 : 0));
        out[4] = 0;
        out[8] = (byte) sequence;
        out[9] = (byte) (sequence >>> 8);
        putShortLe(out, 10, crc16(out, 10));
        out[12] = (byte) cmdSet;
        out[13] = (byte) cmdId;
        System.arraycopy(payload, 0, out, 14, payload.length);
        putIntLe(out, length - 4, (int) crc32(out, length - 4));
        return out;
    }

    private static int crc16(byte[] data, int length) {
        int crc = 0x3AA3;
        for (int i = 0; i < length; i++) {
            crc ^= data[i] & 0xFF;
            for (int bit = 0; bit < 8; bit++) crc = (crc & 1) != 0 ? (crc >>> 1) ^ 0xA001 : crc >>> 1;
        }
        return crc & 0xFFFF;
    }

    private static long crc32(byte[] data, int length) {
        long crc = 0x00003AA3L;
        for (int i = 0; i < length; i++) {
            crc ^= data[i] & 0xFFL;
            for (int bit = 0; bit < 8; bit++) crc = (crc & 1L) != 0 ? (crc >>> 1) ^ 0xEDB88320L : crc >>> 1;
        }
        return crc & 0xFFFFFFFFL;
    }

    private static int readIntLe(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16) | ((data[offset + 3] & 0xFF) << 24);
    }

    private static void putIntLe(byte[] data, int offset, int value) {
        data[offset] = (byte) value;
        data[offset + 1] = (byte) (value >>> 8);
        data[offset + 2] = (byte) (value >>> 16);
        data[offset + 3] = (byte) (value >>> 24);
    }

    private static void putShortLe(byte[] data, int offset, int value) {
        data[offset] = (byte) value;
        data[offset + 1] = (byte) (value >>> 8);
    }

    static int sequenceFromFrame(byte[] frame) {
        return (frame[8] & 0xFF) | ((frame[9] & 0xFF) << 8);
    }
}
