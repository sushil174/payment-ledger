// Day 5b, piece 3: ReentrantLock vs ReentrantReadWriteLock vs StampedLock, read-heavy.
// Run from the repo root: java demos/ReadHeavyLocks.java
//
// A mini ledger: an array of balances that always sums to zero.
// Readers sum the array (and check it is zero); writers move money between two slots.

interface Balances {
    long sum();

    void move(int from, int to, long amount);
}

// One lock for everything: readers block each other too.
static final class ExclusiveBalances implements Balances {
    private final long[] slots;
    private final ReentrantLock lock = new ReentrantLock();

    ExclusiveBalances(int size) {
        slots = new long[size];
    }

    public long sum() {
        lock.lock();
        try {
            return total(slots);
        } finally {
            lock.unlock();
        }
    }

    public void move(int from, int to, long amount) {
        lock.lock();
        try {
            slots[from] -= amount;
            slots[to] += amount;
        } finally {
            lock.unlock();
        }
    }
}

// Many readers at once, or one writer.
static final class ReadWriteBalances implements Balances {
    private final long[] slots;
    private final ReentrantReadWriteLock rw = new ReentrantReadWriteLock();

    ReadWriteBalances(int size) {
        slots = new long[size];
    }

    public long sum() {
        rw.readLock().lock();
        try {
            return total(slots);
        } finally {
            rw.readLock().unlock();
        }
    }

    public void move(int from, int to, long amount) {
        rw.writeLock().lock();
        try {
            slots[from] -= amount;
            slots[to] += amount;
        } finally {
            rw.writeLock().unlock();
        }
    }
}

// Optimistic read: no lock at all, then check whether a writer got in.
static final class StampedBalances implements Balances {
    private final long[] slots;
    private final StampedLock sl = new StampedLock();

    StampedBalances(int size) {
        slots = new long[size];
    }

    public long sum() {
        long stamp = sl.tryOptimisticRead(); // 0 if a writer holds the lock right now
        long result = total(slots); // may see a half-done move...
        if (sl.validate(stamp)) {
            return result; // ...but no writer ran during the read, so it didn't
        }
        stamp = sl.readLock(); // a writer got in: fall back to a real read lock
        try {
            return total(slots);
        } finally {
            sl.unlockRead(stamp);
        }
    }

    public void move(int from, int to, long amount) {
        long stamp = sl.writeLock();
        try {
            slots[from] -= amount;
            slots[to] += amount;
        } finally {
            sl.unlockWrite(stamp);
        }
    }
}

static long total(long[] slots) {
    long sum = 0;
    for (long s : slots) {
        sum += s;
    }
    return sum;
}

volatile boolean running; // piece 2: workers must see the stop signal

/** Runs the workload for the given time; returns operations per second. */
long measure(Balances balances, int size, int threads, int writePercent, Duration duration)
        throws InterruptedException {
    AtomicLong ops = new AtomicLong();
    AtomicLong broken = new AtomicLong();
    CountDownLatch start = new CountDownLatch(1);
    List<Thread> workers = new ArrayList<>();
    running = true;
    for (int t = 0; t < threads; t++) {
        workers.add(Thread.ofPlatform().start(() -> {
            var random = ThreadLocalRandom.current();
            long mine = 0;
            try {
                start.await();
            } catch (InterruptedException e) {
                return;
            }
            while (running) {
                if (random.nextInt(100) < writePercent) {
                    balances.move(random.nextInt(size), random.nextInt(size), random.nextInt(1, 1000));
                } else if (balances.sum() != 0) {
                    broken.incrementAndGet();
                }
                mine++;
            }
            ops.addAndGet(mine);
        }));
    }
    start.countDown();
    Thread.sleep(duration);
    running = false;
    for (Thread w : workers) {
        w.join();
    }
    if (broken.get() > 0) {
        throw new IllegalStateException(balances.getClass().getSimpleName() + " saw " + broken + " bad sums");
    }
    return ops.get() * 1000 / duration.toMillis();
}

void main() throws InterruptedException {
    int threads = Runtime.getRuntime().availableProcessors();
    Duration duration = Duration.ofSeconds(1);
    IO.println("threads: " + threads + ", " + duration.toMillis() + " ms per cell, million ops/sec\n");
    IO.println(String.format("%-28s %14s %14s %14s", "workload", "ReentrantLock", "ReadWriteLock", "StampedLock"));

    // warm-up so the JIT has compiled everything before we measure
    for (int size : new int[] {8, 2000}) {
        measure(new ExclusiveBalances(size), size, threads, 5, duration);
        measure(new ReadWriteBalances(size), size, threads, 5, duration);
        measure(new StampedBalances(size), size, threads, 5, duration);
    }

    for (int size : new int[] {8, 2000}) {
        for (int writePercent : new int[] {1, 20}) {
            long exclusive = measure(new ExclusiveBalances(size), size, threads, writePercent, duration);
            long readWrite = measure(new ReadWriteBalances(size), size, threads, writePercent, duration);
            long stamped = measure(new StampedBalances(size), size, threads, writePercent, duration);
            String label = (size == 8 ? "short reads" : "long reads") + " (" + size + "), " + writePercent + "% writes";
            IO.println(String.format(
                    "%-28s %14.2f %14.2f %14.2f", label, exclusive / 1e6, readWrite / 1e6, stamped / 1e6));
        }
    }
}
