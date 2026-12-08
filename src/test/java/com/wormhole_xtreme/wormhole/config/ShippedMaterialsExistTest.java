package com.wormhole_xtreme.wormhole.config;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import com.wormhole_xtreme.wormhole.model.ring.Ring;
import com.wormhole_xtreme.wormhole.model.ring.RingYamlManager;

/**
 * Every material this plugin ships by name has to exist in the Minecraft version it targets.
 *
 * <p>Materials named in `config.yml` and in the shape files are text, resolved at runtime.
 * The compiler never sees them, so a material that Minecraft renames or removes compiles
 * perfectly and then fails on a live server — a palette that silently resolves to nothing,
 * or a gate that cannot be detected because its frame material no longer exists.
 *
 * <p>That risk arrives with every Minecraft version bump, and a bump is exactly when nobody
 * is looking at the shipped defaults. This checks them against whatever API the build is
 * compiled against, so raising the target version is what runs the test.
 */
class ShippedMaterialsExistTest
{
    /** A run of capitals, digits and underscores: how a material name is written. */
    private static final Pattern CANDIDATE = Pattern.compile("\\b[A-Z][A-Z0-9_]{2,}\\b");

    /**
     * Words that look like materials but are this plugin's own vocabulary.
     *
     * <p>Listed explicitly rather than guessed at, so a genuine material never gets skipped
     * by a rule that was trying to be clever.
     */
    private static final List<String> NOT_MATERIALS = Arrays.asList(
        "MATERIAL_GROUPS", "PORTAL_MATERIAL", "IRIS_MATERIAL", "STARGATE_MATERIAL",
        "ACTIVE_MATERIAL", "SIGN_MATERIAL", "CHEVRON_MATERIAL", "LIGHT_TICKS", "WOOSH_TICKS",
        "REDSTONE_ACTIVATED", "TRUE", "FALSE", "WALL_SIGN", "DHD");

    /**
     * Settings whose value is a colour name, which looks exactly like a material name.
     *
     * <p>Skipped by key rather than by adding GREEN, GRAY and the rest to
     * {@code NOT_MATERIALS}: those are colour names here and could be part of a real material
     * name somewhere else, and a list of them would quietly grow every time a default colour
     * changed. Matching the key says what is actually true -- the value on this line was never
     * meant to be a material.
     */
    private static final Pattern COLOUR_SETTING = Pattern.compile("^sign-color-[a-z-]++\s*+:");

    private static List<Path> shippedResources() throws IOException
    {
        final List<Path> files = new ArrayList<>();
        final Path config = Paths.get("src/main/resources/config.yml");
        if (Files.exists(config))
        {
            files.add(config);
        }
        for (final String folder : List.of("gate", "dhd"))
        {
            final Path shapes = Paths.get("src/main/resources/shapes/" + folder);
            if (Files.isDirectory(shapes))
            {
                // try-with-resources: Files.list holds an open directory handle until closed.
                try (Stream<Path> listing = Files.list(shapes))
                {
                    for (final Path p : listing.toList())
                    {
                        if (p.getFileName().toString().endsWith(".shape"))
                        {
                            files.add(p);
                        }
                    }
                }
            }
        }
        return files;
    }

    @Test
    void everyMaterialNamedInShippedFilesResolves() throws Exception
    {
        final Set<String> unknown = new TreeSet<>();
        final Set<String> checked = new TreeSet<>();

        for (final Path file : shippedResources())
        {
            for (final String line : Files.readAllLines(file))
            {
                // Comment lines describe materials that may be examples rather than
                // defaults, and an example naming something from another version is not a
                // shipped default that will fail.
                final String code = line.trim();
                if (code.startsWith("#"))
                {
                    continue;
                }
                if (COLOUR_SETTING.matcher(code).find())
                {
                    continue;
                }
                final Matcher m = CANDIDATE.matcher(code);
                while (m.find())
                {
                    final String name = m.group();
                    if (NOT_MATERIALS.contains(name))
                    {
                        continue;
                    }
                    checked.add(name);
                    if (Material.matchMaterial(name) == null)
                    {
                        unknown.add(name + "  (in " + file.getFileName() + ")");
                    }
                }
            }
        }

        assertFalse(checked.isEmpty(), "no material names were found, so this proved nothing");
        assertTrue(unknown.isEmpty(),
            "shipped files name materials that do not exist in the targeted Minecraft version: " + unknown);
    }

    @Test
    void theRingDefaultsNameMaterialsThatExist()
    {
        // Ring defaults live in DefaultSettings rather than in the shipped config.yml, so the
        // scan above never sees them. They are plain text resolved at runtime exactly like a
        // shape's materials, and a name that stopped existing would ship unnoticed and only
        // fail when somebody built a ring.
        final Map<ConfigManager.ConfigKeys, String> named =
            new LinkedHashMap<>();
        for (final Setting setting : DefaultSettings.config)
        {
            if ((setting.getName() == ConfigManager.ConfigKeys.RING_DEFAULT_LIGHT)
                || (setting.getName() == ConfigManager.ConfigKeys.RING_DEFAULT_FLASH))
            {
                named.put(setting.getName(), String.valueOf(setting.getValue()));
            }
        }

        assertEquals(2, named.size(), "a ring material default was added or renamed");
        for (final Map.Entry<ConfigManager.ConfigKeys, String> entry : named.entrySet())
        {
            assertNotNull(Material.matchMaterial(entry.getValue()),
                entry.getKey() + " defaults to " + entry.getValue()
                    + ", which does not exist in the targeted Minecraft version");
        }

        // The ring material is what a pair falls back to when its own slab cannot be read, so
        // it has to be something a ring could actually have been laid in.
        assertTrue(Ring.isUsableAsRing(RingYamlManager.FALLBACK_MATERIAL),
            RingYamlManager.FALLBACK_MATERIAL + " is the ring fallback and must be something a ring could be laid in");
    }

    @Test
    void theMaterialsTheCodeFallsBackOnStillExist()
    {
        // The built-in defaults, used when a shape and a palette both say nothing. These are
        // referenced as enum constants so the compiler does check them — this is here so
        // that the set is written down in one place, and so a future replacement of the
        // constants with names does not lose the check.
        for (final Material material : new Material[] {
            Material.OBSIDIAN, Material.WATER, Material.STONE, Material.GLOWSTONE,
            Material.OAK_WALL_SIGN, Material.AIR, Material.LEVER, Material.STONE_BUTTON })
        {
            assertNotNull(Material.matchMaterial(material.name()),
                material + " is a built-in default and must resolve by name");
        }
    }
}
