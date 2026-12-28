// Day 5b, piece 5: virtual threads vs platform threads, for waiting work and for CPU work.
// Run from the repo root: java demos/VirtualThreads.java

final LongAdder sink = new LongAdder(); // keeps the JIT from deleting the CPU work as unused

/** Submits `tasks` copies of `work`, waits for all of them, prints how long it took. */
void time(String label, ExecutorService executor, int tasks, Callable<Void> work) {
    long start = System.nanoTime();
    try (executor) { // close() waits for every submitted task (Java 19+)
        for (int i = 0; i < tasks; i++) {
            executor.submit(work);
        }
    }
    long ms = (System.nanoTime() - start) / 1_000_000;
    IO.println(String.format("  %-44s %,7d ms", label, ms));
}

// Callable, not Runnable: Callable.call() may throw checked exceptions like InterruptedException.
Callable<Void> waitFor(Duration d) {
    return () -> {
        Thread.sleep(d); // stands in for a DB query or an HTTP call
        return null;
    };
}

Callable<Void> burnCpu() {
    return () -> {
        double x = 0;
        for (int i = 0; i < 200_000; i++) {
            x += Math.sqrt(i);
        }
        sink.add((long) x);
        return null;
    };
}

void main() throws Exception {
    int cores = Runtime.getRuntime().availableProcessors();

    IO.println("1) A virtual thread can resume on a different carrier after blocking:");
    Thread hopper = Thread.ofVirtual().start(() -> {
        for (int i = 0; i < 3; i++) {
            IO.println("  " + Thread.currentThread());
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                return;
            }
        }
    });
    // keep the carriers busy with other virtual threads so the hopper gets moved around
    try (var busy = Executors.newVirtualThreadPerTaskExecutor()) {
        for (int i = 0; i < 1_000; i++) {
            busy.submit(waitFor(Duration.ofMillis(10)));
        }
        hopper.join();
    }

    IO.println("\n2) 10,000 tasks, each waits 100 ms:");
    Duration wait = Duration.ofMillis(100);
    time("platform pool of 200 (like Tomcat)", Executors.newFixedThreadPool(200), 10_000, waitFor(wait));
    time(
            "platform thread per task (10,000 OS threads)",
            Executors.newThreadPerTaskExecutor(Thread.ofPlatform().factory()),
            10_000,
            waitFor(wait));
    time("virtual thread per task", Executors.newVirtualThreadPerTaskExecutor(), 10_000, waitFor(wait));

    IO.println("\n3) 100,000 virtual threads, each waits 1 s:");
    time("virtual thread per task", Executors.newVirtualThreadPerTaskExecutor(), 100_000, waitFor(Duration.ofSeconds(1)));

    IO.println("\n4) 10,000 CPU-bound tasks (no waiting):");
    for (int warmup = 0; warmup < 2; warmup++) { // let the JIT compile burnCpu first
        try (var ex = Executors.newFixedThreadPool(cores)) {
            for (int i = 0; i < 2_000; i++) {
                ex.submit(burnCpu());
            }
        }
    }
    time("platform pool of " + cores + " (one per core)", Executors.newFixedThreadPool(cores), 10_000, burnCpu());
    time("virtual thread per task", Executors.newVirtualThreadPerTaskExecutor(), 10_000, burnCpu());
}
