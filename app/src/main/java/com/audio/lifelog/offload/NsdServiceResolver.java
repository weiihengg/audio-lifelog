package com.audio.lifelog.offload;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import com.audio.lifelog.sync.SyncTarget;

import java.net.InetAddress;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Production discovery adapter. NsdManager takes the service type without the {@code .local}
 * suffix and appends it during DNS-SD; the trailing-dot source conflict is recorded verbatim in
 * {@code 07-service-type-notation-decision.md}. Discovery is bounded so a missing receiver
 * cannot hang the worker, and no socket or responder is touched in JVM tests.
 */
public final class NsdServiceResolver implements ServiceResolver {
    /** NsdManager form of the agreed {@code _lifelog._tcp.local.} service. */
    public static final String SERVICE_TYPE = "_lifelog._tcp";

    private static final long DEFAULT_TIMEOUT_MILLIS = 5000L;

    private final Context context;
    private final long timeoutMillis;

    public NsdServiceResolver(Context context) {
        this(context, DEFAULT_TIMEOUT_MILLIS);
    }

    NsdServiceResolver(Context context, long timeoutMillis) {
        this.context = Objects.requireNonNull(context, "context").getApplicationContext();
        this.timeoutMillis = timeoutMillis;
    }

    @Override
    public SyncTarget resolve() {
        NsdManager manager = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        if (manager == null) {
            return SyncTarget.unresolved();
        }
        CountDownLatch settled = new CountDownLatch(1);
        AtomicReference<SyncTarget> found = new AtomicReference<>(SyncTarget.unresolved());
        NsdManager.DiscoveryListener listener = discoveryListener(manager, settled, found);
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener);
            settled.await(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            return SyncTarget.unresolved();
        } finally {
            try {
                manager.stopServiceDiscovery(listener);
            } catch (RuntimeException ignored) {
                // Already stopped by a callback; nothing left to clean up.
            }
        }
        return found.get();
    }

    private NsdManager.DiscoveryListener discoveryListener(NsdManager manager,
            CountDownLatch settled, AtomicReference<SyncTarget> found) {
        return new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String type, int errorCode) {
                settled.countDown();
            }

            @Override
            public void onStopDiscoveryFailed(String type, int errorCode) {
                settled.countDown();
            }

            @Override
            public void onDiscoveryStarted(String type) {
                // Wait for onServiceFound; starting is not discovery.
            }

            @Override
            public void onDiscoveryStopped(String type) {
                settled.countDown();
            }

            @Override
            public void onServiceFound(NsdServiceInfo info) {
                manager.resolveService(info, resolveListener(settled, found));
            }

            @Override
            public void onServiceLost(NsdServiceInfo info) {
                // A lost advertisement must not clear an already resolved target.
            }
        };
    }

    private static NsdManager.ResolveListener resolveListener(CountDownLatch settled,
            AtomicReference<SyncTarget> found) {
        return new NsdManager.ResolveListener() {
            @Override
            public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                settled.countDown();
            }

            @Override
            public void onServiceResolved(NsdServiceInfo info) {
                InetAddress address = info.getHost();
                int port = info.getPort();
                if (address != null && port > 0 && port <= 65535) {
                    found.set(SyncTarget.of(address.getHostAddress(), port));
                }
                settled.countDown();
            }
        };
    }
}
