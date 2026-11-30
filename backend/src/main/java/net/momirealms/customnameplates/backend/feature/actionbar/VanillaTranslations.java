/*
 *  Copyright (C) <2024> <XiaoMoMi>
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package net.momirealms.customnameplates.backend.feature.actionbar;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.text.Component;
import net.momirealms.customnameplates.api.ConfigManager;
import net.momirealms.customnameplates.api.CustomNameplates;
import net.momirealms.customnameplates.api.helper.AdventureHelper;
import org.apache.commons.io.FileUtils;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Translates the vanilla texts of captured action bars into each player's client language,
 * so that their width can be measured. Language files are read from the languages folder,
 * the server jar (en_us) or downloaded from Mojang.
 */
public class VanillaTranslations {

    private static final String EN_US = "en_us";
    private static final String MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String RESOURCES_URL = "https://resources.download.minecraft.net/";
    private static final Pattern LANGUAGE_CODE = Pattern.compile("[a-z0-9_]{2,16}");
    private static final Pattern VERSION_ID = Pattern.compile("[A-Za-z0-9._-]+");
    private static final Pattern SHA1 = Pattern.compile("[0-9a-f]{40}");
    // Each language takes about 1 MB in memory, and a modified client could ask for all of them
    private static final int MAX_LANGUAGES = 32;

    private final CustomNameplates plugin;
    private final String version;
    private final @Nullable Path folder;
    private final Map<String, Map<String, String>> languages = new ConcurrentHashMap<>();
    private final Set<String> requested = ConcurrentHashMap.newKeySet();
    private final Object indexLock = new Object();
    private @Nullable Map<String, String> languageHashes;
    private boolean indexFetched;
    private volatile boolean closed;

    public VanillaTranslations(CustomNameplates plugin) {
        this.plugin = plugin;
        this.version = readVersion();
        this.folder = VERSION_ID.matcher(version).matches() ? plugin.getDataDirectory().resolve("languages").resolve(version) : null;
    }

    public void load() {
        preload(EN_US);
        plugin.getScheduler().async().execute(this::deleteOtherVersions);
    }

    public void unload() {
        this.closed = true;
        this.languages.clear();
    }

    /**
     * Starts loading a language in the background if it is not loaded yet.
     *
     * @param locale the client language code
     */
    public void preload(@Nullable String locale) {
        String code = normalize(locale);
        if (code == null || closed || languages.containsKey(code)) return;
        if (!code.equals(EN_US) && requested.size() >= MAX_LANGUAGES) return;
        if (requested.add(code)) {
            plugin.getScheduler().async().execute(() -> loadLanguage(code));
        }
    }

    /**
     * Translates the vanilla texts of a MiniMessage string into a client language.
     * The string is returned unchanged if that language is not loaded yet.
     *
     * @param miniMessage the MiniMessage string
     * @param locale the client language code
     * @return the translated MiniMessage string
     */
    public String translate(String miniMessage, @Nullable String locale) {
        // <tr also covers <translate, <tr_or and <translate_or, and <lang covers <lang_or
        if (!miniMessage.contains("<lang") && !miniMessage.contains("<tr")) return miniMessage;
        String code = normalize(locale);
        if (code == null) return miniMessage;
        Function<String, String> lookup = lookup(code);
        if (lookup == null) {
            preload(code);
            return miniMessage;
        }
        try {
            Component component = AdventureHelper.miniMessage().deserialize(miniMessage);
            Component rendered = VanillaTranslationRenderer.INSTANCE.render(component, lookup);
            return rendered.equals(component) ? miniMessage : AdventureHelper.componentToMiniMessage(rendered);
        } catch (RuntimeException e) {
            plugin.debug(() -> "Failed to translate the actionbar " + miniMessage + ": " + e);
            return miniMessage;
        }
    }

    // The client falls back to en_us for keys its language lacks
    private @Nullable Function<String, String> lookup(String code) {
        Map<String, String> language = languages.get(code);
        if (language == null) return null;
        Map<String, String> fallback = languages.get(EN_US);
        if (fallback == null || fallback == language) return language::get;
        return key -> {
            String template = language.get(key);
            return template != null ? template : fallback.get(key);
        };
    }

    private void loadLanguage(String code) {
        try {
            Map<String, String> language = readLanguage(code);
            if (language != null && !closed) {
                languages.put(code, language);
            }
        } catch (IOException | RuntimeException e) {
            plugin.getPluginLogger().warn("Failed to load the vanilla language " + code, e);
        }
    }

    private @Nullable Map<String, String> readLanguage(String code) throws IOException {
        Path file = folder == null ? null : folder.resolve(code + ".json");
        if (file != null && Files.isRegularFile(file)) {
            return VanillaTranslationRenderer.parseLanguage(Files.readString(file, StandardCharsets.UTF_8));
        }
        if (code.equals(EN_US)) {
            try (InputStream in = plugin.getPlatform().getServerResource("assets/minecraft/lang/en_us.json")) {
                if (in != null) {
                    return VanillaTranslationRenderer.parseLanguage(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        if (file == null || !ConfigManager.downloadVanillaLanguages()) return null;
        Map<String, String> hashes = languageHashes();
        String hash = hashes == null ? null : hashes.get(code);
        if (hash == null || !SHA1.matcher(hash).matches()) return null;
        byte[] bytes = download(RESOURCES_URL + hash.substring(0, 2) + "/" + hash, hash);
        Map<String, String> language = VanillaTranslationRenderer.parseLanguage(new String(bytes, StandardCharsets.UTF_8));
        save(file, bytes);
        plugin.getPluginLogger().info("Downloaded the vanilla language " + code + " for Minecraft " + version);
        return language;
    }

    // The asset index is fetched once per load; if it fails, the error is logged by the first language that needed it
    private @Nullable Map<String, String> languageHashes() throws IOException {
        synchronized (indexLock) {
            if (!indexFetched) {
                indexFetched = true;
                languageHashes = fetchLanguageHashes();
            }
            return languageHashes;
        }
    }

    private Map<String, String> fetchLanguageHashes() throws IOException {
        JsonObject manifest = JsonParser.parseString(new String(download(MANIFEST_URL, null), StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject versionEntry = null;
        for (JsonElement element : manifest.getAsJsonArray("versions")) {
            JsonObject entry = element.getAsJsonObject();
            if (version.equals(entry.get("id").getAsString())) {
                versionEntry = entry;
                break;
            }
        }
        if (versionEntry == null) {
            throw new IOException("Minecraft " + version + " is not in Mojang's version manifest");
        }
        JsonObject versionJson = parse(download(versionEntry.get("url").getAsString(), versionEntry.get("sha1").getAsString()));
        JsonObject assetIndex = versionJson.getAsJsonObject("assetIndex");
        JsonObject objects = parse(download(assetIndex.get("url").getAsString(), assetIndex.get("sha1").getAsString())).getAsJsonObject("objects");
        Map<String, String> hashes = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : objects.entrySet()) {
            String path = entry.getKey();
            if (path.startsWith("minecraft/lang/") && path.endsWith(".json")) {
                String code = path.substring("minecraft/lang/".length(), path.length() - ".json".length());
                hashes.put(code, entry.getValue().getAsJsonObject().get("hash").getAsString());
            }
        }
        return hashes;
    }

    private void save(Path file, byte[] bytes) {
        Path temp = null;
        try {
            Files.createDirectories(file.getParent());
            temp = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
            Files.write(temp, bytes);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            plugin.getPluginLogger().warn("Failed to save the vanilla language file " + file, e);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                }
            }
        }
    }

    // Language files change between Minecraft versions, so only the current version's folder is kept
    private void deleteOtherVersions() {
        if (folder == null) return;
        Path root = folder.getParent();
        if (!Files.isDirectory(root)) return;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root, Files::isDirectory)) {
            for (Path path : stream) {
                if (!path.equals(folder)) {
                    FileUtils.deleteDirectory(path.toFile());
                }
            }
        } catch (IOException e) {
            plugin.getPluginLogger().warn("Failed to delete old vanilla language files", e);
        }
    }

    // The id Mojang uses for this version, from the server jar
    private String readVersion() {
        try (InputStream in = plugin.getPlatform().getServerResource("version.json")) {
            if (in != null) {
                JsonObject json = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                if (json.has("id") && json.has("world_version")) {
                    return json.get("id").getAsString();
                }
            }
        } catch (IOException | RuntimeException e) {
            plugin.debug(() -> "Failed to read version.json from the server: " + e);
        }
        return plugin.getServerVersion();
    }

    private static JsonObject parse(byte[] bytes) {
        return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static byte[] download(String url, @Nullable String sha1) throws IOException {
        URLConnection connection = URI.create(url).toURL().openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(10000);
        byte[] bytes;
        try (InputStream in = connection.getInputStream()) {
            bytes = in.readAllBytes();
        }
        if (sha1 != null && !HexFormat.of().formatHex(sha1(bytes)).equalsIgnoreCase(sha1)) {
            throw new IOException("Checksum mismatch for " + url);
        }
        return bytes;
    }

    private static byte[] sha1(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-1").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static @Nullable String normalize(@Nullable String locale) {
        if (locale == null) return null;
        String code = locale.toLowerCase(Locale.ROOT);
        return LANGUAGE_CODE.matcher(code).matches() ? code : null;
    }
}
