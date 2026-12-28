// Two threads transfer in opposite directions (A->B, B->A), each locking `from` then `to`:
// with lock() they deadlock; with tryLock + timeout + back-off they finish.
// Run from the repo root: java demos/TryLockDeadlock.java

import java.lang.management.*;

static final class Account {
    final String name;
    final ReentrantLock lock = new ReentrantLock();
    long balance;

    Account(String name, long balance) {
        this.name = name;
        this.balance = balance;
    }
}

static final int TRANSFERS = 1_000_000;

void lockTransfer(Account from, Account to) {
    from.lock.lock();
    try {
        to.lock.lock();
        try {
            from.balance -= 1;
            to.balance += 1;
        } finally {
            to.lock.unlock();
        }
    } finally {
        from.lock.unlock();
    }
}

// Returns how many retries this transfer needed.
int tryLockTransfer(Account from, Account to) throws InterruptedException {
    int retries = 0;
    while (true) {
        if (from.lock.tryLock(1, TimeUnit.MILLISECONDS)) {
            try {
                if (to.lock.tryLock(1, TimeUnit.MILLISECONDS)) {
                    try {
                        from.balance -= 1;
                        to.balance += 1;
                        return retries;
                    } finally {
                        to.lock.unlock();
                    }
                }
            } finally {
                from.lock.unlock(); // didn't get `to`: let go of `from` so the other thread can finish
            }
        }
        retries++;
        // random, so the two threads don't retry in lockstep and collide forever (livelock)
        LockSupport.parkNanos(ThreadLocalRandom.current().nextLong(1_000, 50_000));
    }
}

void main() throws InterruptedException {
    IO.println("--- part 1: lock() ---");
    Account a = new Account("A", 1_000), b = new Account("B", 1_000);
    Thread t1 = Thread.ofPlatform().name("T1 (A->B)").daemon().start(() -> {
        for (int i = 0; i < TRANSFERS; i++) lockTransfer(a, b);
    });
    Thread t2 = Thread.ofPlatform().name("T2 (B->A)").daemon().start(() -> {
        for (int i = 0; i < TRANSFERS; i++) lockTransfer(b, a);
    });
    t1.join(3_000);
    t2.join(3_000);
    ThreadMXBean mx = ManagementFactory.getThreadMXBean();
    long[] stuck = mx.findDeadlockedThreads();
    if (stuck == null) {
        IO.println("finished without deadlock this time (it's a race: rerun)");
    } else {
        for (ThreadInfo info : mx.getThreadInfo(stuck)) {
            IO.println("DEADLOCK: " + info.getThreadName() + " waits for a lock held by " + info.getLockOwnerName());
        }
        IO.println("(these daemon threads stay stuck forever; nothing can wake them)");
    }

    IO.println("\n--- part 2: tryLock(1 ms) + release + random back-off ---");
    Account c = new Account("C", 1_000), d = new Account("D", 1_000);
    AtomicLong retries = new AtomicLong();
    long start = System.nanoTime();
    Thread t3 = Thread.ofPlatform().name("T3 (C->D)").start(() -> {
        try {
            for (int i = 0; i < TRANSFERS; i++) retries.addAndGet(tryLockTransfer(c, d));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    });
    Thread t4 = Thread.ofPlatform().name("T4 (D->C)").start(() -> {
        try {
            for (int i = 0; i < TRANSFERS; i++) retries.addAndGet(tryLockTransfer(d, c));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    });
    t3.join();
    t4.join();
    long ms = (System.nanoTime() - start) / 1_000_000;
    IO.println(String.format("%,d transfers in %,d ms, %,d retries", 2 * TRANSFERS, ms, retries.get()));
    IO.println("C + D = " + (c.balance + d.balance) + " (started at 2000)");
}
