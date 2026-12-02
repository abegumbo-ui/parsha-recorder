package com.parsharec;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Joins two AAC .m4a files end to end without re-encoding (both are recorded with the same settings). */
final class Merger {
    private Merger() {}

    /** Writes a then b into out. Returns the total length in microseconds. */
    static long join(File a, File b, File out) throws IOException {
        MediaMuxer mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        boolean started = false;
        MediaExtractor ea = new MediaExtractor();
        MediaExtractor eb = new MediaExtractor();
        try {
            ea.setDataSource(a.getAbsolutePath());
            eb.setDataSource(b.getAbsolutePath());
            int ta = audioTrack(ea), tb = audioTrack(eb);
            MediaFormat fa = ea.getTrackFormat(ta), fb = eb.getTrackFormat(tb);
            if (fa.getInteger(MediaFormat.KEY_SAMPLE_RATE) != fb.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    || fa.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != fb.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                throw new IOException("Audio formats differ");
            int track = mux.addTrack(fa);
            mux.start();
            started = true;
            long frameUs = 1024L * 1_000_000L / fa.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            long end = copy(ea, ta, mux, track, 0, frameUs);
            return copy(eb, tb, mux, track, end, frameUs);
        } finally {
            ea.release();
            eb.release();
            try { if (started) mux.stop(); } catch (RuntimeException ignored) {}
            mux.release();
        }
    }

    private static int audioTrack(MediaExtractor ex) throws IOException {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) return i;
        }
        throw new IOException("No audio track");
    }

    /** Copies every sample, shifting time so the first one lands at {@code offsetUs}. Returns the time just after the last sample. */
    private static long copy(MediaExtractor ex, int track, MediaMuxer mux, int outTrack, long offsetUs, long frameUs) throws IOException {
        ex.selectTrack(track);
        ByteBuffer buf = ByteBuffer.allocate(1 << 17);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long first = -1, last = offsetUs - frameUs;
        int n = 0;
        while (true) {
            int size = ex.readSampleData(buf, 0);
            if (size < 0) break;
            long t = ex.getSampleTime();
            if (first < 0) first = t;
            long pts = offsetUs + (t - first);
            int flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
            info.set(0, size, pts, flags);
            mux.writeSampleData(outTrack, buf, info);
            last = pts;
            n++;
            ex.advance();
        }
        if (n == 0) throw new IOException("Empty audio");
        return last + frameUs;
    }

    /** True when the file opens, has an audio track, and is not much shorter than expected. */
    static boolean playable(File f, long expectedUs) {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(f.getAbsolutePath());
            int t = audioTrack(ex);
            MediaFormat fmt = ex.getTrackFormat(t);
            if (fmt.containsKey(MediaFormat.KEY_DURATION) && fmt.getLong(MediaFormat.KEY_DURATION) < expectedUs * 0.9) return false;
            return f.length() > 0;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            ex.release();
        }
    }
}
