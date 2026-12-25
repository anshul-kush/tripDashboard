package com.tablet.tripdashboard;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

/**
 * Lightweight on-demand ELM327 Bluetooth SPP client.
 * Connects only when requested by the user and stops cleanly on disconnect.
 */
public final class ObdClient {

    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    public static final class ObdSnapshot {
        public boolean connected;
        public String deviceName = "";
        public double batteryVolts;
        public int coolantC;
        public int rpm;
        public int maxRpm;
        public int speedKmh;
        public int engineLoadPct;
        public int boostKpa;
        public int peakBoostKpa;
        public double instantKmpl;
        public double sessionAvgKmpl;
        public double idleFuelL;
        public int ecoRpmPct;
        public int highRpmPct;
    }

    public interface Listener {
        void onObdUpdate(ObdSnapshot snapshot);
        void onObdStatus(String status, boolean connected);
    }

    private volatile boolean running = false;
    private Thread worker;
    private BluetoothSocket socket;

    public boolean isRunning() {
        return running;
    }

    public void connect(Listener listener) {
        if (running) return;
        running = true;
        worker = new Thread(() -> runLoop(listener), "ObdSppWorker");
        worker.start();
    }

    public void disconnect() {
        running = false;
        closeSocket();
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
    }

    private void closeSocket() {
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
        socket = null;
    }

    private void runLoop(Listener listener) {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            running = false;
            listener.onObdStatus("Turn Bluetooth ON first", false);
            return;
        }

        BluetoothDevice target = findObdDevice(adapter);
        if (target == null) {
            running = false;
            listener.onObdStatus("Pair OBDII in Bluetooth Settings first", false);
            return;
        }

        listener.onObdStatus("Connecting to " + target.getName() + "...", false);
        try {
            adapter.cancelDiscovery();
            socket = target.createRfcommSocketToServiceRecord(SPP_UUID);
            socket.connect();
        } catch (Exception e) {
            closeSocket();
            running = false;
            listener.onObdStatus("OBD connect failed (check ignition ON)", false);
            return;
        }

        ObdSnapshot snap = new ObdSnapshot();
        snap.connected = true;
        snap.deviceName = target.getName() != null ? target.getName() : "OBDII";
        listener.onObdStatus("OBD Connected (" + snap.deviceName + ")", true);

        try {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            sendCmd(in, out, "ATZ", 600);
            sendCmd(in, out, "ATE0", 150);
            sendCmd(in, out, "ATL0", 150);
            sendCmd(in, out, "ATS0", 150);
            sendCmd(in, out, "ATSP0", 250);

            long lastTick = System.currentTimeMillis();
            double totalFuelL = 0.0;
            double totalDistKm = 0.0;
            int rpmSamples = 0, ecoSamples = 0, highSamples = 0;

            while (running && socket != null && socket.isConnected()) {
                long now = System.currentTimeMillis();
                double dtHours = Math.max(0.1, (now - lastTick) / 3600000.0);
                lastTick = now;

                String voltRaw = sendCmd(in, out, "ATRV", 150);
                double v = parseVolts(voltRaw);
                if (v > 0) snap.batteryVolts = v;

                int[] bRpm = parseBytes(sendCmd(in, out, "010C", 180), 0x41, 0x0C, 2);
                if (bRpm != null) {
                    snap.rpm = ((bRpm[0] * 256) + bRpm[1]) / 4;
                    if (snap.rpm > snap.maxRpm) snap.maxRpm = snap.rpm;
                    if (snap.rpm > 300) {
                        rpmSamples++;
                        if (snap.rpm >= 1000 && snap.rpm <= 2200) ecoSamples++;
                        else if (snap.rpm > 2500) highSamples++;
                        snap.ecoRpmPct = Math.round(ecoSamples * 100f / rpmSamples);
                        snap.highRpmPct = Math.round(highSamples * 100f / rpmSamples);
                    }
                }

                int[] bSpd = parseBytes(sendCmd(in, out, "010D", 150), 0x41, 0x0D, 1);
                if (bSpd != null) snap.speedKmh = bSpd[0];

                int[] bCool = parseBytes(sendCmd(in, out, "0105", 150), 0x41, 0x05, 1);
                if (bCool != null) snap.coolantC = bCool[0] - 40;

                int[] bLoad = parseBytes(sendCmd(in, out, "0104", 150), 0x41, 0x04, 1);
                if (bLoad != null) snap.engineLoadPct = Math.round(bLoad[0] * 100f / 255f);

                int[] bMap = parseBytes(sendCmd(in, out, "010B", 150), 0x41, 0x0B, 1);
                if (bMap != null) {
                    snap.boostKpa = Math.max(0, bMap[0] - 101);
                    if (snap.boostKpa > snap.peakBoostKpa) snap.peakBoostKpa = snap.boostKpa;
                }

                int[] bMaf = parseBytes(sendCmd(in, out, "0110", 150), 0x41, 0x10, 2);
                if (bMaf != null) {
                    double mafGs = ((bMaf[0] * 256) + bMaf[1]) / 100.0;
                    // Diesel AFR ~14.5, density ~835 g/L -> L/h
                    double lph = (mafGs * 3600.0) / (14.5 * 835.0);
                    double stepFuel = lph * dtHours;
                    totalFuelL += stepFuel;
                    if (snap.speedKmh < 2 && snap.rpm > 300) {
                        snap.idleFuelL += stepFuel;
                    } else if (snap.speedKmh >= 2 && lph > 0.05) {
                        snap.instantKmpl = snap.speedKmh / lph;
                        totalDistKm += snap.speedKmh * dtHours;
                    }
                    if (totalFuelL > 0.001) {
                        snap.sessionAvgKmpl = totalDistKm / totalFuelL;
                    }
                }

                listener.onObdUpdate(snap);
                Thread.sleep(600);
            }
        } catch (Exception e) {
            if (running) {
                listener.onObdStatus("OBD disconnected", false);
            }
        } finally {
            running = false;
            closeSocket();
            snap.connected = false;
            listener.onObdUpdate(snap);
        }
    }

    private static BluetoothDevice findObdDevice(BluetoothAdapter adapter) {
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded == null) return null;
        for (BluetoothDevice d : bonded) {
            String n = d.getName() != null ? d.getName().toUpperCase() : "";
            if (n.contains("OBD") || n.contains("ELM") || n.contains("VGATE") || n.contains("VEEPEAK")) {
                return d;
            }
        }
        return null;
    }

    private static String sendCmd(InputStream in, OutputStream out, String cmd, int waitMs) throws Exception {
        while (in.available() > 0) in.read();
        out.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        StringBuilder sb = new StringBuilder();
        long deadline = System.currentTimeMillis() + waitMs + 600;
        byte[] buf = new byte[128];
        while (System.currentTimeMillis() < deadline) {
            if (in.available() > 0) {
                int n = in.read(buf);
                if (n > 0) {
                    String chunk = new String(buf, 0, n, StandardCharsets.US_ASCII);
                    sb.append(chunk);
                    if (sb.indexOf(">") >= 0) break;
                }
            } else {
                Thread.sleep(25);
            }
        }
        return sb.toString().replace("\r", " ").replace("\n", " ").replace(">", "").trim();
    }

    private static double parseVolts(String raw) {
        if (raw == null) return 0.0;
        try {
            String cleaned = raw.replaceAll("[^0-9.]", "");
            return cleaned.isEmpty() ? 0.0 : Double.parseDouble(cleaned);
        } catch (Exception e) {
            return 0.0;
        }
    }

    private static int[] parseBytes(String raw, int modeResp, int pid, int count) {
        if (raw == null) return null;
        String hex = raw.replaceAll("\\s+", "").toUpperCase();
        String prefix = String.format("%02X%02X", modeResp, pid);
        int idx = hex.indexOf(prefix);
        if (idx < 0) return null;
        int start = idx + 4;
        if (hex.length() < start + count * 2) return null;
        int[] out = new int[count];
        try {
            for (int i = 0; i < count; i++) {
                out[i] = Integer.parseInt(hex.substring(start + i * 2, start + i * 2 + 2), 16);
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }
}
