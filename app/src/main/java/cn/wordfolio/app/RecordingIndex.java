package cn.wordfolio.app;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.Map;

/** Exact words, with separate English accents and regional or language-wide recordings for other courses. */
final class RecordingIndex {
    private final Map<String, Entry> entries = new HashMap<>();

    RecordingIndex(Reader source) throws IOException {
        try (BufferedReader rows = new BufferedReader(source)) {
            String line;
            while ((line = rows.readLine()) != null) {
                String[] fields = line.split("\t", -1);
                if (fields.length != 6 || fields[2].isEmpty() || fields[2].contains("/") || fields[2].contains("\\")) {
                    continue;
                }
                entries.putIfAbsent(key(fields[0], fields[1]), new Entry(fields));
            }
        }
    }

    Entry find(String word, String languageTag) {
        Entry exact = entries.get(key(languageTag, word));
        if (exact != null) return exact;
        if ("es-ES".equals(languageTag)) return entries.get(key("es", word));
        if ("ja-JP".equals(languageTag)) return entries.get(key("ja", word));
        if ("fr-FR".equals(languageTag)) return entries.get(key("fr", word));
        return null;
    }

    private static String key(String tag, String word) {
        return tag + '\t' + Normalizer.normalize(word.trim(), Normalizer.Form.NFC);
    }

    static final class Entry {
        final String languageTag, word, filename, author, license, licenseUrl;

        Entry(String[] fields) {
            languageTag = fields[0];
            word = fields[1];
            filename = fields[2].replace(' ', '_');
            author = fields[3];
            license = fields[4];
            licenseUrl = fields[5];
        }

        String fileId() {
            try {
                // Wikimedia's upload paths use the MD5 of the UTF-8 title with underscores.
                byte[] md5 = MessageDigest.getInstance("MD5").digest(filename.getBytes(StandardCharsets.UTF_8));
                char[] hex = "0123456789abcdef".toCharArray();
                StringBuilder result = new StringBuilder(32);
                for (byte b : md5) result.append(hex[(b & 255) >>> 4]).append(hex[b & 15]);
                return result.toString();
            } catch (NoSuchAlgorithmException unavailable) {
                throw new IllegalStateException(unavailable);
            }
        }

        URI audioUri() {
            String id = fileId();
            return https("upload.wikimedia.org", "/wikipedia/commons/" + id.charAt(0) + "/" + id.substring(0, 2) + "/" + filename);
        }

        URI sourceUri() { return https("commons.wikimedia.org", "/wiki/File:" + filename); }

        private static URI https(String host, String path) {
            try {
                return new URI("https", host, path, null);
            } catch (URISyntaxException invalidTitle) {
                throw new IllegalArgumentException(invalidTitle);
            }
        }
    }
}
