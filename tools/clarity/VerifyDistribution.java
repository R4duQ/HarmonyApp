import com.harmony.core.model.ClarityNative;
import com.harmony.core.model.ClarityStudio;
import com.harmony.desktop.AppDirs;
import com.harmony.desktop.dsp.WindowsClarity;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Test-only entry point. Run against the packaged class path, resource path
 * and runtime in an isolated copy of the Windows app image. No media devices,
 * network, user settings or real library are opened.
 */
public final class VerifyDistribution {
    private static void require(boolean value, String message) {
        if (!value) throw new IllegalStateException(message);
    }

    public static void main(String[] args) throws Exception {
        Path resources = Path.of(System.getProperty("compose.application.resources.dir"));
        require(Files.isRegularFile(resources.resolve("harmonyeq.dll")), "Missing DSP");
        require(WindowsClarity.INSTANCE.getAvailable(), "Packaged WindowsClarity unavailable");
        if (Boolean.getBoolean("harmony.clarityPreview")) {
            require("Harmony Clarity".equals(AppDirs.INSTANCE.getAppName()), "Profile conflict");
        }
        StringBuilder report = new StringBuilder("Clarity Studio ");
        report.append(ClarityStudio.VERSION).append(" / ").append(AppDirs.INSTANCE.getAppName());
        for (int mode = 0; mode < 3; mode++) {
            long token = ClarityNative.create(48000, 2);
            require(token != 0, "Creation failed");
            try {
                int frames = 4096;
                float[] settings = new float[ClarityStudio.PATCH];
                settings[0] = 1;
                settings[6] = 3;
                settings[7] = 20;
                settings[8] = 20000;
                settings[9] = mode;
                settings[15] = 30;
                int latency = ClarityNative.update(token, settings, 1);
                require(latency == (mode == 1 ? 96 : 1008), "Delay");
                ByteBuffer pcm = ByteBuffer.allocateDirect(frames*8).order(ByteOrder.nativeOrder());
                for (int i = 0; i < frames; i++) {
                    pcm.putFloat(i*8, 0.125f);
                    pcm.putFloat(i*8+4, -0.125f);
                }
                float[] info = new float[ClarityStudio.READOUT];
                int n = ClarityNative.process(token, pcm, frames, null, false, info);
                require(n + latency == frames, "Priming");
                require(Math.abs(pcm.getFloat(0) - 0.125 * Math.pow(10, 3.0/20)) < 1e-6, "Gain");
                require(pcm.getFloat(0) == -pcm.getFloat(4), "Stereo");
                require(ClarityNative.process(token, pcm, frames, null, true, info) == latency, "Tail");
                require(ClarityNative.process(token, pcm, frames, null, true, info) == 0, "Double tail");
                require(info[0] == 48000 && info[2] == latency && info[3] == mode, "Telemetry");
                report.append("\nMode ").append(mode).append("  ").append(latency)
                    .append(" frames  ").append(frames).append(" in/out  Gain +3 dB  OK");
            } finally {
                ClarityNative.destroy(token);
            }
        }
        if (args.length == 1) Files.writeString(Path.of(args[0]), report, StandardOpenOption.CREATE_NEW);
        System.out.println(report);
    }
}
