// Day 5b, piece 2: visibility. A thread that never sees another thread's write.
// Run from the repo root: java demos/StopFlag.java

boolean plainRunning = true; // no visibility guarantee across threads
volatile boolean volatileRunning = true; // every read sees the latest write

void main() throws InterruptedException {
    IO.println("--- plain boolean ---");
    Thread plain = Thread.ofPlatform().daemon().start(() -> {
        long spins = 0;
        while (plainRunning) {
            spins++;
        }
        IO.println("plain worker stopped after " + spins + " spins");
    });
    Thread.sleep(1000); // let the JIT compile the hot loop
    plainRunning = false;
    IO.println("main: plainRunning = false");
    plain.join(3000);
    IO.println(plain.isAlive() ? "plain worker STILL RUNNING 3s later: it never saw the write" : "plain worker exited");

    IO.println("\n--- volatile boolean ---");
    Thread vol = Thread.ofPlatform().daemon().start(() -> {
        long spins = 0;
        while (volatileRunning) {
            spins++;
        }
        IO.println("volatile worker stopped after " + spins + " spins");
    });
    Thread.sleep(1000);
    volatileRunning = false;
    IO.println("main: volatileRunning = false");
    vol.join(3000);
    IO.println(vol.isAlive() ? "volatile worker STILL RUNNING" : "volatile worker exited");
}
