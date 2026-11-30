package cn.wordfolio.app;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public final class RecordingStoreTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private final String rows = "en-US\thello\tEn-us-hello.ogg\tVoice A\tCC0\thttps://creativecommons.org/publicdomain/zero/1.0/\n" +
            "en-GB\thello\tEn-uk-hello.ogg\tVoice B\tCC0\thttps://creativecommons.org/publicdomain/zero/1.0/\n" +
            "fr-FR\tcafé\tFr-café.ogg\tVoice C\tCC0\thttps://creativecommons.org/publicdomain/zero/1.0/\n";
    private final byte[] clip = {11, 22, 33};

    private RecordingIndex index() throws IOException { return new RecordingIndex(new StringReader(rows)); }

    @Test public void lookupRequiresRequestedAccentAndExactWord() throws Exception {
        RecordingIndex index = index();
        assertEquals("Voice B", index.find("hello", "en-GB").author);
        assertNull(index.find("hello", "en-AU"));
        assertNull(index.find("Hello", "en-US"));
        assertNull(index.find("hello there", "en-GB"));
        assertEquals("café", index.find("cafe\u0301", "fr-FR").word);
    }

    @Test public void languageWideRecordingsFollowRegionalOnesOnlyForNonEnglish() throws Exception {
        String license = "\tSpeaker\tCC0\thttps://creativecommons.org/publicdomain/zero/1.0/\n";
        RecordingIndex index = new RecordingIndex(new StringReader(rows
                + "es\thola\tVoice-1.ogg" + license + "es-ES\thola\tVoice-2.ogg" + license
                + "es\tlibro\tVoice-3.ogg" + license + "en\ttest\tVoice-4.ogg" + license));
        assertEquals("es-ES", index.find("hola", "es-ES").languageTag);
        assertEquals("es", index.find("libro", "es-ES").languageTag);
        assertNull(index.find("test", "en-US"));
        assertNull(index.find("test", "en-GB"));
    }

    @Test public void constructedAddressesAreOfficialAndUtf8Encoded() throws Exception {
        RecordingIndex.Entry us = index().find("hello", "en-US");
        assertEquals("https://upload.wikimedia.org/wikipedia/commons/5/52/En-us-hello.ogg", us.audioUri().toASCIIString());
        RecordingIndex.Entry french = index().find("café", "fr-FR");
        assertEquals("https://commons.wikimedia.org/wiki/File:Fr-caf%C3%A9.ogg", french.sourceUri().toASCIIString());
    }

    @Test public void bundledClipWorksWithoutAnyNetwork() throws Exception {
        RecordingStore store = new RecordingStore(temp.getRoot(), entry -> new ByteArrayInputStream(clip),
                entry -> { throw new AssertionError("Bundled source should win"); });
        assertArrayEquals(clip, Files.readAllBytes(store.local(index().find("hello", "en-GB")).toPath()));
    }

    @Test public void secondPlayCanUseDownloadedClipOfflineWithoutCrossingAccents() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        RecordingStore store = new RecordingStore(temp.getRoot(), entry -> { throw new FileNotFoundException(); },
                entry -> {
                    if (calls.incrementAndGet() > 1) throw new IOException("Offline");
                    return new ByteArrayInputStream(clip);
                });
        RecordingIndex index = index();
        assertNull(store.local(index.find("hello", "en-US")));
        File us = store.fetch(index.find("hello", "en-US"));
        assertEquals(us, store.local(index.find("hello", "en-US")));
        assertThrows(IOException.class, () -> store.fetch(index.find("hello", "en-GB")));
        assertEquals(2, calls.get());
    }

    @Test public void slowDownloadLeavesBundledClipsAndMissesAvailable() throws Exception {
        CountDownLatch connected = new CountDownLatch(1), release = new CountDownLatch(1);
        RecordingIndex index = index();
        RecordingStore store = new RecordingStore(temp.getRoot(), entry -> {
            if ("en-GB".equals(entry.languageTag)) return new ByteArrayInputStream(clip);
            throw new FileNotFoundException();
        }, entry -> {
            connected.countDown();
            try {
                if (!release.await(4, TimeUnit.SECONDS)) throw new IOException("Timeout");
            } catch (InterruptedException e) { throw new IOException(e); }
            return new ByteArrayInputStream(clip);
        });
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<File> slow = workers.submit(() -> store.fetch(index.find("hello", "en-US")));
            assertTrue(connected.await(2, TimeUnit.SECONDS));
            Future<File> british = workers.submit(() -> store.local(index.find("hello", "en-GB")));
            assertArrayEquals(clip, Files.readAllBytes(british.get(2, TimeUnit.SECONDS).toPath()));
            assertNull(store.local(index.find("café", "fr-FR")));
            assertFalse(slow.isDone());
            release.countDown();
            assertTrue(slow.get(2, TimeUnit.SECONDS).isFile());
        } finally {
            release.countDown();
            workers.shutdownNow();
        }
    }

    @Test public void interruptedBodyIsDiscardedAndCanBeRetried() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        RecordingStore store = new RecordingStore(temp.getRoot(), entry -> { throw new FileNotFoundException(); },
                entry -> calls.incrementAndGet() > 1 ? new ByteArrayInputStream(clip) : new InputStream() {
                    @Override public int read() throws IOException { throw new IOException("Truncated"); }
                });
        RecordingIndex.Entry entry = index().find("hello", "en-US");
        assertThrows(IOException.class, () -> store.fetch(entry));
        assertEquals(0, temp.getRoot().list().length);
        assertArrayEquals(clip, Files.readAllBytes(store.fetch(entry).toPath()));
    }
}
