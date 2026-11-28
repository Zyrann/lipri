package com.smartbuilder.dev;

import com.smartbuilder.execute.MoveTrace;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.gl.GlTimer;

/** Dev-only GPU timing, using the exact Yarn 1.21.1 MinecraftClient.render
 * GlTimer query. Its interval covers rendering through framebuffer blit,
 * before swapBuffers/FPS limiting. Never block waiting for a GPU result.
 * Per-frame collection uses primitive counters; file output happens at exit. */
public final class GpuProfile {
    private static final String OUTPUT=System.getProperty("smartbuilder.gpuprofile");
    private static final long BIN_NANOS=100_000;
    private static final long[] bins=new long[5001];
    private static GlTimer.Query last;
    private static long count,total,min=Long.MAX_VALUE,max;

    static {
        if(OUTPUT!=null) Runtime.getRuntime().addShutdownHook(new Thread(GpuProfile::write,"SmartBuilder GPU profile writer"));
    }

    private GpuProfile() {}

    public static boolean enabled() { return OUTPUT!=null; }

    public static void frame(GlTimer.Query query) {
        if(!enabled() || query==null || query==last || !query.isResultAvailable()) return;
        last=query;
        if(!MoveTrace.enabled()) return;
        // Yarn GlTimer.Query caches an available result, so this does not
        // perform the blocking queryResult path for an unfinished GPU query.
        long nanos=query.queryResult();
        if(nanos<=0) return;
        count++;
        total+=nanos;
        min=Math.min(min,nanos);
        max=Math.max(max,nanos);
        bins[(int)Math.min(bins.length-1,nanos/BIN_NANOS)]++;
    }

    private static void write() {
        try {
            var file=Path.of(OUTPUT);
            Files.createDirectories(file.toAbsolutePath().getParent());
            var text=new StringBuilder(40_000);
            text.append("{\"scope\":\"vanilla render through framebuffer blit, active build traces only\",\"frames\":").append(count)
                .append(",\"gpu_total_ns\":").append(total).append(",\"gpu_min_ns\":").append(count==0?0:min)
                .append(",\"gpu_max_ns\":").append(max).append(",\"bin_width_ns\":").append(BIN_NANOS)
                .append(",\"last_bin_is_overflow\":true,\"bins\":[");
            for(int i=0;i<bins.length;i++) { if(i>0) text.append(','); text.append(bins[i]); }
            text.append("]}\n");
            Files.writeString(file,text,StandardCharsets.UTF_8);
        } catch(Exception failure) {
            System.err.println("SmartBuilder could not write the GPU profile: "+failure);
        }
    }
}
