package rikka.shizuku.server.api;

import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

import java.io.IOException;
import java.io.Closeable;
import java.util.concurrent.TimeUnit;

import moe.shizuku.server.IRemoteProcess;
import rikka.shizuku.server.util.Logger;
import rikka.shizuku.server.util.HandlerUtil;
import rikka.shizuku.server.util.ParcelFileDescriptorUtil;

public class RemoteProcessHolder extends IRemoteProcess.Stub {

    private static final Logger LOGGER = new Logger("RemoteProcessHolder");

    private final Process process;
    private ParcelFileDescriptor in;
    private ParcelFileDescriptor out;
    private ParcelFileDescriptor err;

    private final IBinder owner;
    private boolean linked;
    private boolean released;
    private final DeathRecipient onOwnerDied = this::destroy;
    private final Runnable checkExit = this::releaseIfExited;

    public RemoteProcessHolder(Process process, IBinder token) {
        this.process = process;
        this.owner = token;
        synchronized (this) {
            if (owner != null) {
                try {
                    owner.linkToDeath(onOwnerDied, 0);
                    linked = true;
                } catch (RemoteException e) {
                    destroy();
                    LOGGER.w(e, "Process owner already gone");
                    return;
                }
            }
            // Clients can abandon a process without ever calling waitFor(). The
            // fallback poll also covers sessions where no client token was found.
            HandlerUtil.getMainHandler().postDelayed(checkExit, 2000);
        }
    }

    private synchronized void releaseIfExited() {
        if (released) return;
        if (process.isAlive()) {
            HandlerUtil.getMainHandler().postDelayed(checkExit, 2000);
        } else {
            releaseOwner();
        }
    }

    private synchronized void releaseOwner() {
        boolean wasLinked = linked;
        linked = false;
        HandlerUtil.getMainHandler().removeCallbacks(checkExit);
        if (wasLinked && owner != null) {
            try {
                owner.unlinkToDeath(onOwnerDied, 0);
            } catch (java.util.NoSuchElementException ignored) {
                // Binder death and normal process exit can race.
            }
        }
        // The client holds a dup of each read side; closing our copies releases the
        // transfer threads without discarding bytes that are already in the pipe.
        closeQuietly(in);
        closeQuietly(out);
        closeQuietly(err);
        in = null;
        out = null;
        err = null;
        released = true;
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (IOException ignored) {
        }
    }

    @Override
    public synchronized ParcelFileDescriptor getOutputStream() {
        if (released) throw new IllegalStateException("Process is closed");
        if (out == null) {
            try {
                out = ParcelFileDescriptorUtil.pipeTo(process.getOutputStream());
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return out;
    }

    @Override
    public synchronized ParcelFileDescriptor getInputStream() {
        if (released) throw new IllegalStateException("Process is closed");
        if (in == null) {
            try {
                in = ParcelFileDescriptorUtil.pipeFrom(process.getInputStream());
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return in;
    }

    @Override
    public synchronized ParcelFileDescriptor getErrorStream() {
        if (released) throw new IllegalStateException("Process is closed");
        if (err == null) {
            try {
                err = ParcelFileDescriptorUtil.pipeFrom(process.getErrorStream());
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return err;
    }

    @Override
    public int waitFor() {
        try {
            int result = process.waitFor();
            releaseOwner();
            return result;
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public int exitValue() {
        int result = process.exitValue();
        releaseOwner();
        return result;
    }

    @Override
    public void destroy() {
        process.destroy();
        // Unblock transfer threads even when a process ignores SIGTERM.
        closeQuietly(process.getOutputStream());
        closeQuietly(process.getInputStream());
        closeQuietly(process.getErrorStream());
        releaseOwner();
    }

    @Override
    public boolean alive() throws RemoteException {
        try {
            this.exitValue();
            return false;
        } catch (IllegalThreadStateException e) {
            return true;
        }
    }

    @Override
    public boolean waitForTimeout(long timeout, String unitName) throws RemoteException {
        TimeUnit unit = TimeUnit.valueOf(unitName);
        long startTime = System.nanoTime();
        long rem = unit.toNanos(timeout);

        do {
            try {
                exitValue();
                return true;
            } catch (IllegalThreadStateException ex) {
                if (rem > 0) {
                    try {
                        Thread.sleep(
                                Math.min(TimeUnit.NANOSECONDS.toMillis(rem) + 1, 100));
                    } catch (InterruptedException e) {
                        throw new IllegalStateException();
                    }
                }
            }
            rem = unit.toNanos(timeout) - (System.nanoTime() - startTime);
        } while (rem > 0);
        return false;
    }
}
