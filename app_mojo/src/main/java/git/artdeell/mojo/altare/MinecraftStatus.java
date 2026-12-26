package git.artdeell.mojo.altare;

import org.json.JSONObject;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Java Edition Server List Ping for the address returned by the selected Altare server. */
final class MinecraftStatus {
    final int online, max;
    final long response;
    final double tps;
    final String version;

    private MinecraftStatus(JSONObject data, long millis) {
        JSONObject players = data.optJSONObject("players");
        online = players == null ? -1 : players.optInt("online", -1);
        max = players == null ? -1 : players.optInt("max", -1);
        response = millis;
        // Optional server extension; vanilla status packets do not include tick rate.
        double rate = data.optDouble("tps", -1);
        tps = rate >= 0 && Double.isFinite(rate) ? rate : -1;
        JSONObject info = data.optJSONObject("version");
        version = info == null ? "" : info.optString("name");
    }

    static MinecraftStatus fetch(String address) throws Exception {
        int split = address.lastIndexOf(':');
        String host = address.substring(0, split);
        int port = Integer.parseInt(address.substring(split + 1));
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        byte[] hostname = host.getBytes(StandardCharsets.UTF_8);
        if (hostname.length == 0 || hostname.length > 255) throw new IOException();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 3500);
            socket.setSoTimeout(3500);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream handshake = new DataOutputStream(bytes);
            handshake.writeByte(0);
            writeVarInt(handshake, 763); // Java Edition 1.20
            writeVarInt(handshake, hostname.length);
            handshake.write(hostname);
            handshake.writeShort(port);
            handshake.writeByte(1); // status
            OutputStream out = socket.getOutputStream();
            writeVarInt(out, bytes.size());
            bytes.writeTo(out);
            long sent = android.os.SystemClock.elapsedRealtime();
            out.write(new byte[]{1, 0});
            out.flush();
            DataInputStream in = new DataInputStream(socket.getInputStream());
            int packet = readVarInt(in);
            if (packet > 131072 || readVarInt(in) != 0) throw new IOException();
            int length = readVarInt(in);
            if (length > packet) throw new IOException();
            byte[] json = new byte[length];
            in.readFully(json);
            return new MinecraftStatus(new JSONObject(new String(json, StandardCharsets.UTF_8)),
                    android.os.SystemClock.elapsedRealtime() - sent);
        }
    }

    private static int readVarInt(DataInputStream in) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 21; shift += 7) {
            int b = in.readUnsignedByte();
            value |= (b & 127) << shift;
            if (b < 128) return value;
        }
        throw new IOException();
    }

    private static void writeVarInt(OutputStream out, int value) throws IOException {
        while (value > 127) {
            out.write(128 | (value & 127));
            value >>>= 7;
        }
        out.write(value);
    }
}
