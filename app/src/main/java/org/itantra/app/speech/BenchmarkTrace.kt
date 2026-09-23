package org.itantra.app.speech

/** Content-free diagnostic measurements. Durations are measured, never inferred from text. */
object BenchmarkTrace {
    fun record(stage: String, durationMs: Long, processingMs: Long) {
        android.util.Log.i("ITantraBenchmark",
            "stage=$stage audioMs=$durationMs processingMs=$processingMs " +
                "processCpuMs=${android.os.Process.getElapsedCpuTime()} pssKb=${android.os.Debug.getPss()}")
    }
}
