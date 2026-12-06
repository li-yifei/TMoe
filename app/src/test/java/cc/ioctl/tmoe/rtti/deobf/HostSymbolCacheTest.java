package cc.ioctl.tmoe.rtti.deobf;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class HostSymbolCacheTest {

    private static final class MemoryStore implements HostSymbolCache.Store {
        final Map<String, String> map = new HashMap<>();

        @Override
        public String get(String key) {
            return map.get(key);
        }

        @Override
        public void put(String key, String value) {
            map.put(key, value);
        }

        @Override
        public void remove(String key) {
            map.remove(key);
        }
    }

    @Test
    public void skipsIndexOnWarmHitAndInvalidatesOnFingerprintChange() throws Exception {
        MemoryStore store = new MemoryStore();
        AtomicInteger indexCalls = new AtomicInteger();
        AtomicInteger computeCalls = new AtomicInteger();

        HostSymbolCache.IndexProvider provider = () -> {
            indexCalls.incrementAndGet();
            return null;
        };
        HostSymbolCache.DescriptorSupplier supplier = idx -> {
            int n = computeCalls.incrementAndGet();
            return new String[]{"La01;->m" + n + "()V", "f" + n};
        };

        // Cold run: computes and stores
        String first = HostSymbolCache.resolve(store, "fp-13.4.4", provider,
                "sample", 2, supplier, d -> d[0] + "|" + d[1]);
        assertEquals("La01;->m1()V|f1", first);
        assertEquals(1, indexCalls.get());
        assertEquals(1, computeCalls.get());

        // Warm run: never invokes index provider or supplier
        String second = HostSymbolCache.resolve(store, "fp-13.4.4", provider,
                "sample", 2, supplier, d -> d[0] + "|" + d[1]);
        assertEquals("La01;->m1()V|f1", second);
        assertEquals(1, indexCalls.get());
        assertEquals(1, computeCalls.get());

        // Host updated: fingerprint mismatch triggers fresh resolution
        String third = HostSymbolCache.resolve(store, "fp-13.5.0", provider,
                "sample", 2, supplier, d -> d[0] + "|" + d[1]);
        assertEquals("La01;->m2()V|f2", third);
        assertEquals(2, indexCalls.get());
        assertEquals(2, computeCalls.get());
    }

    @Test
    public void evictsAndRecomputesWhenCachedDescriptorFailsReflection() throws Exception {
        MemoryStore store = new MemoryStore();
        store.put("host_sym_v1_broken", "fp-1\nLstale;->gone()V");
        AtomicInteger indexCalls = new AtomicInteger();

        String result = HostSymbolCache.resolve(store, "fp-1",
                () -> {
                    indexCalls.incrementAndGet();
                    return null;
                },
                "broken", 1,
                idx -> new String[]{"Lfresh;->ok()V"},
                d -> {
                    if (d[0].contains("stale")) {
                        throw new NoSuchMethodException(d[0]);
                    }
                    return d[0];
                });

        assertEquals("Lfresh;->ok()V", result);
        assertEquals(1, indexCalls.get());
        assertEquals("fp-1\nLfresh;->ok()V", store.get("host_sym_v1_broken"));
    }

    @Test
    public void hostClassPredicateMatchesRepackagedAndOriginalPackagesOnly() {
        assertTrue(HostDexIndex.isHostClass("La01;", "Lorg/telegram/ui/"));
        assertTrue(HostDexIndex.isHostClass("Lorg/telegram/ui/SettingsActivity;", "Lorg/telegram/ui/"));
        assertFalse(HostDexIndex.isHostClass("Lorg/telegram/messenger/UserConfig;", "Lorg/telegram/ui/"));
        assertFalse(HostDexIndex.isHostClass("Lcom/google/android/recaptcha/internal/zz;", "Lorg/telegram/ui/"));
        assertFalse(HostDexIndex.isHostClass("Lorg/webrtc/PeerConnection;", "Lorg/telegram/messenger/"));
    }
}
