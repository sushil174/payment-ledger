// Day 5b, piece 4: synchronized vs AtomicLong vs LongAdder, as more threads hammer one counter.
// Run from the repo root: java demos/Counters.java

interface Counter {
    void increment();

    long total();
}

static final class SynchronizedCounter implements Counter {
    private long value;

    public synchronized void increment() {
        value++;
    }

    public synchronized long total() {
        return value;
    }
}

// One long, updated with a CAS loop: every thread fights over the same cache line.
static final class AtomicCounter implements Counter {
    private final AtomicLong value = new AtomicLong();

    public void increment() {
        value.incrementAndGet();
    }

    public long total() {
        return value.get();
    }
}

// Striped cells: under contention, threads spread across cells; total() adds them up.
static final class AdderCounter implements Counter {
    private final LongAdder value = new LongAdder();

    public void increment() {
        value.increment();
    }

    public long total() {
        return value.sum();
    }
}

volatile boolean running;

/** Runs `threads` threads incrementing for the given time; returns increments per second. */
long measure(Counter counter, int threads, Duration duration) throws InterruptedException {
    long[] perThread = new long[threads]; // each thread's own count, to check nothing was lost
    CountDownLatch start = new CountDownLatch(1);
    List<Thread> workers = new ArrayList<>();
    running = true;
    for (int t = 0; t < threads; t++) {
        int index = t;
        workers.add(Thread.ofPlatform().start(() -> {
            long mine = 0;
            try {
                start.await();
            } catch (InterruptedException e) {
                return;
            }
            while (running) {
                counter.increment();
                mine++;
            }
            perThread[index] = mine; // join() below makes this write visible to main
        }));
    }
    start.countDown();
    Thread.sleep(duration);
    running = false;
    long expected = 0;
    for (int t = 0; t < threads; t++) {
        workers.get(t).join();
        expected += perThread[t];
    }
    if (counter.total() != expected) {
        throw new IllegalStateException(
                counter.getClass().getSimpleName() + " lost " + (expected - counter.total()) + " increments");
    }
    return expected * 1000 / duration.toMillis();
}

void main() throws InterruptedException {
    int cores = Runtime.getRuntime().availableProcessors();
    Duration duration = Duration.ofMillis(700);
    int[] threadCounts = IntStream.of(1, 2, 4, 8, cores)
            .filter(n -> n <= cores)
            .distinct()
            .toArray();

    for (int i = 0; i < 2; i++) { // warm-up
        measure(new SynchronizedCounter(), cores, duration);
        measure(new AtomicCounter(), cores, duration);
        measure(new AdderCounter(), cores, duration);
    }

    IO.println("million increments/sec, " + duration.toMillis() + " ms per cell\n");
    IO.println(String.format("%-8s %14s %14s %14s", "threads", "synchronized", "AtomicLong", "LongAdder"));
    for (int threads : threadCounts) {
        long sync = measure(new SynchronizedCounter(), threads, duration);
        long atomic = measure(new AtomicCounter(), threads, duration);
        long adder = measure(new AdderCounter(), threads, duration);
        IO.println(String.format("%-8d %14.1f %14.1f %14.1f", threads, sync / 1e6, atomic / 1e6, adder / 1e6));
    }
}
