package com.wormhole_xtreme.wormhole.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.wormhole_xtreme.wormhole.command.handlers.BeamCommand;
import com.wormhole_xtreme.wormhole.command.handlers.ConfigCommand;
import com.wormhole_xtreme.wormhole.command.handlers.CooldownCommand;
import com.wormhole_xtreme.wormhole.command.handlers.CustomCommand;
import com.wormhole_xtreme.wormhole.command.handlers.ExportCommand;
import com.wormhole_xtreme.wormhole.command.handlers.FreyaCommand;
import com.wormhole_xtreme.wormhole.command.handlers.GateCommand;
import com.wormhole_xtreme.wormhole.command.handlers.GateEditCommand;
import com.wormhole_xtreme.wormhole.command.handlers.LangCommand;
import com.wormhole_xtreme.wormhole.command.handlers.MaterialCommand;
import com.wormhole_xtreme.wormhole.command.handlers.MirrorCommand;
import com.wormhole_xtreme.wormhole.command.handlers.OwnerCommand;
import com.wormhole_xtreme.wormhole.command.handlers.RedstoneCommand;
import com.wormhole_xtreme.wormhole.command.handlers.RegenerateCommand;
import com.wormhole_xtreme.wormhole.command.handlers.RestrictCommand;
import com.wormhole_xtreme.wormhole.command.handlers.RingCommand;
import com.wormhole_xtreme.wormhole.command.handlers.StatsCommand;
import com.wormhole_xtreme.wormhole.command.handlers.TimeoutsCommand;
import com.wormhole_xtreme.wormhole.command.handlers.WooshDepthCommand;
import com.wormhole_xtreme.wormhole.config.ConfigManager;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint;
import com.wormhole_xtreme.wormhole.model.BuildChoice;
import com.wormhole_xtreme.wormhole.model.MaterialGroup;
import com.wormhole_xtreme.wormhole.model.MaterialGroupRegistry;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.ShapeAliases;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.StargateShape;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.model.V3ShapeRegistry;
import com.wormhole_xtreme.wormhole.model.beam.BeamDestination;
import com.wormhole_xtreme.wormhole.model.beam.BeamManager;
import com.wormhole_xtreme.wormhole.model.mirror.MirrorManager;
import com.wormhole_xtreme.wormhole.model.mirror.MirrorPresetRegistry;
import com.wormhole_xtreme.wormhole.model.mirror.QuantumMirror;
import com.wormhole_xtreme.wormhole.model.ring.Ring;
import com.wormhole_xtreme.wormhole.model.ring.RingPermissions;
import com.wormhole_xtreme.wormhole.permissions.WXPermissions;
import com.wormhole_xtreme.wormhole.permissions.WXPermissions.PermissionType;
import com.wormhole_xtreme.wormhole.utils.LangExport;
import com.wormhole_xtreme.wormhole.utils.MaterialUtils;

/**
 * The one place a {@code /wormhole} subcommand is declared.
 *
 * <p>Dispatch, tab completion and the help text all read this registry. They used to be
 * three hand-maintained lists — an if/else chain, a string array in the tab completer, and
 * two copies of a help sentence — and they had drifted badly: nine subcommands the
 * completer offered were dispatched by nothing at all, while {@code wooshdepth} worked but
 * was never suggested. Anything added here now appears in all three automatically.
 */
public final class SubCommands
{
    // Paired: Sonar only asks for FALSE, but one of the two spelled out and the
    // other named reads like a mistake at every call site.
    private static final String TRUE = "true";
    private static final String FALSE = "false";
    private static final String BUILD = "build";
    private static final String EXPORT = "export";

    /** The verb that makes a thing: a gate's alias for complete, a ring end, a mirror. */
    private static final String CREATE = "create";
    private static final String REMOVE = "remove";
    private static final String COMPLETE = "complete";
    private static final String REGENERATE = "regenerate";
    private static final String REGEN = "regen";
    private static final String OWNER = "owner";
    private static final String REDSTONE = "redstone";
    private static final String LIGHT = "light";
    private static final String PREVIEW = "preview";
    private static final String FLASH = "flash";
    private static final String STYLE = "style";
    private static final String FREYA = "freya";
    private static final String CLEAR = "-clear";

    /**
     * Supplies tab-completion candidates for a subcommand's arguments.
     */
    public interface ArgCompleter
    {
        /**
         * @param sender
         *            who is completing. Bukkit hands this to every tab completer; it is
         *            carried through here so a completion can depend on who is asking --
         *            a player's own beam places being the case that needed it.
         * @param args
         *            the full argument array, including the subcommand at index 0
         * @return candidate completions for the argument being typed
         */
        List<String> complete(CommandSender sender, String[] args);
    }

    /** One subcommand: how to run it, what it is called, and how to complete its arguments. */
    public static final class Entry
    {
        private final String name;
        private final List<String> aliases;
        private final String usage;
        private final SubCommand handler;
        private final boolean dropSubcommandArg;
        private final ArgCompleter completer;
        private boolean hidden;
        private boolean checksOwnPermissions;
        private BiPredicate<CommandSender, String[]> admitsWithoutConfig = (sender, args) -> false;

        Entry(final String name, final List<String> aliases, final String usage,
            final SubCommand handler, final boolean dropSubcommandArg, final ArgCompleter completer)
        {
            this.name = name;
            this.aliases = aliases;
            this.usage = usage;
            this.handler = handler;
            this.dropSubcommandArg = dropSubcommandArg;
            this.completer = completer;
        }

        public String getName() { return name; }

        /**
         * Whether this name is kept working but no longer advertised.
         *
         * <p>The flat gate commands moved under {@code /wormhole gate}, and the four
         * settings commands under {@code /wormhole config}. The old names still dispatch, so
         * nothing in a command block or a script broke, but they are left out of help and
         * tab completion -- otherwise the restructure would have made the list longer rather
         * than shorter.
         *
         * @return true if it is a legacy name
         */
        public boolean isHidden() { return hidden; }

        /**
         * Whether this subcommand checks its own permissions, so {@code /wormhole} must not
         * apply the blanket {@code wormhole.config} gate before dispatching to it.
         *
         * <p>These are the player-facing subcommands: each has its own node, and each
         * verifies it -- per verb, and per gate or ring where ownership matters -- which the
         * one gate up front could only ever be coarser than.
         *
         * @return true if the handler does its own checking
         */
        public boolean checksOwnPermissions() { return checksOwnPermissions; }

        /**
         * Whether {@code /wormhole} may dispatch this without {@code wormhole.config}: always for a
         * subcommand that checks its own permissions, and for the particular verbs an otherwise
         * admin-only subcommand opens to a narrower node.
         *
         * @param sender
         *            whoever typed it
         * @param args
         *            the full argument array, subcommand at index 0
         * @return true if the config gate does not apply
         */
        public boolean admits(final CommandSender sender, final String[] args)
        {
            return checksOwnPermissions || admitsWithoutConfig.test(sender, args);
        }

        public List<String> getAliases() { return aliases; }

        /** @return a one-line usage string for help output */
        public String getUsage() { return usage; }

        /**
         * Runs the subcommand.
         *
         * <p>Handlers come in two shapes. The {@code handlers} package expects the full
         * argument array with the subcommand still at index 0; the older
         * {@link org.bukkit.command.CommandExecutor} classes were written as standalone
         * commands and expect their own arguments to start at index 0. The registry knows
         * which is which so neither had to be rewritten.
         *
         * @param args
         *            the full argument array, subcommand at index 0
         * @return true if the command was handled
         */
        public boolean run(final CommandSender sender, final String[] args)
        {
            final String[] handlerArgs = dropSubcommandArg && args.length > 0
                ? Arrays.copyOfRange(args, 1, args.length)
                : args;
            return handler.execute(sender, handlerArgs);
        }

        /**
         * @param args
         *            the full argument array
         * @return completion candidates for the argument currently being typed
         */
        public List<String> completeArgs(final CommandSender sender, final String[] args)
        {
            return completer == null ? Collections.<String>emptyList() : completer.complete(sender, args);
        }

        /**
         * Whether this subcommand tries to complete its arguments at all.
         *
         * <p>Distinct from getting nothing back from {@link #completeArgs}, which is the
         * ordinary answer when the word being typed is a gate name on a server with no gates.
         * This says whether anyone ever wrote a completer, which is what a guard test can ask.
         *
         * @return true if it has one
         */
        public boolean completesArguments() { return completer != null; }
    }

    private static final Map<String, Entry> BY_NAME = new LinkedHashMap<>();
    private static final List<Entry> ORDERED = new ArrayList<>();

    private SubCommands() {}

    // -----------------------------------------------------------------------
    // Shared argument completers
    // -----------------------------------------------------------------------

    /** Completes the name of an existing gate. */
    private static final ArgCompleter GATE_NAMES = (sender, args) -> args.length == 2 ? gateNames(args[1]) : none();

    /** Completes a gate name, then true/false. */
    private static final ArgCompleter GATE_THEN_BOOLEAN = (sender, args) ->
    {
        if (args.length == 2) return gateNames(args[1]);
        if (args.length == 3) return prefixed(args[2], TRUE, FALSE);
        return none();
    };


    static
    {
        // --- Gate lifecycle -------------------------------------------------
        register("list", aliases(), "/wormhole list [network|mine|owner <player>|top]", new WXList(), true,
            SubCommands::completeList);
        register(BUILD, aliases(), "/wormhole build <shape> [group]", new Build(), true,
            (sender, args) -> completeGateBuild(asGateVerb(args)));
        register(COMPLETE, aliases(), "/wormhole complete <name> [idc=IDC] [net=NET]", new Complete(), true, (sender, args) ->
            // The name is new, so suggesting existing gate names would be actively wrong.
            args.length >= 3 ? prefixed(args[args.length - 1], "idc=", "net=") : none());
        register(REMOVE, aliases("delete"), "/wormhole remove <gate> [-destroy]", new WXRemove(), true,
            (sender, args) ->
            {
                if (args.length == 2)
                {
                    return gateNames(args[1]);
                }
                // Taking the blocks down as well is the one thing the command does not do by
                // default, and the only word it takes here.
                return args.length == 3 ? prefixed(args[2], "-destroy") : none();
            });
        register(REGEN, aliases(REGENERATE), "/wormhole regen <gate> [-shape <shape>] [-fill] [-water] | [-water] | -all",
            new RegenerateCommand(), false,
            (sender, args) -> completeGateRegenerate(asGateVerb(args)));
        register("refresh", aliases(), "/wormhole refresh", new Refresh(), true, null);

        // --- Travel ---------------------------------------------------------
        // Tries a gate first, then a beam destination or place -- see Go's own class comment.
        // Completion offers all three, which is what the command accepts: gate names and public
        // destinations are nobody's secret, and a player's own places are their own to see.
        register("go", aliases(), "/wormhole go <gate|destination>", new Go(), true, (sender, args) ->
            args.length == 2
                ? combine(gateNames(sender, args[1]), travelBeamNames(sender, args[1])) : none());
        register("compass", aliases(), "/wormhole compass [reset]", new Compass(), true,
            (sender, args) -> args.length == 2 ? prefixed(args[1], "reset") : none());
        register("force", aliases(), "/wormhole force <gate|-all>", new Force(), true, GATE_NAMES);
        // Another player's name is offered only to whoever may look them up.
        register("stats", aliases(), "/wormhole stats [player]", new StatsCommand(), false, (sender, args) ->
            ((args.length == 2) && (sender != null) && sender.hasPermission(StatsCommand.OTHERS))
                ? playerNames(args[1]) : none());

        // Checks wormhole.export itself, so the console and an op without wormhole.config may run it.
        register(EXPORT, aliases(), "/wormhole export sqlite", new ExportCommand(), false, (sender, args) ->
            args.length == 2 ? prefixed(args[1], "sqlite") : none());

        // --- Per-gate settings ----------------------------------------------
        register(OWNER, aliases(), "/wormhole owner <gate> [player]",
            new OwnerCommand(), false, (sender, args) ->
            {
                if (args.length == 2)
                {
                    return gateNames(args[1]);
                }
                return args.length == 3 ? playerNames(args[2]) : none();
            });
        register("idc", aliases(), "/wormhole idc <gate> [code|-clear]", new WXIDC(), true, (sender, args) ->
            {
                if (args.length == 2)
                {
                    return gateNames(args[1]);
                }
                // The code itself is theirs to invent; -clear is the one word that is ours.
                return args.length == 3 ? prefixed(args[2], CLEAR) : none();
            });
        register(REDSTONE, aliases(), "/wormhole redstone <gate> [true|false]",
            new RedstoneCommand(), false, GATE_THEN_BOOLEAN);
        register("custom", aliases(), "/wormhole custom <gate|-all|-clean> [true|false|-confirm]",
            new CustomCommand(), false, (sender, args) ->
            {
                if (args.length == 2)
                {
                    final List<String> out = new ArrayList<>(gateNames(args[1]));
                    out.addAll(prefixed(args[1], "-all", "-clean"));
                    return out;
                }
                if (args.length == 3)
                {
                    return "-clean".equalsIgnoreCase(args[1])
                        ? prefixed(args[2], "-confirm")
                        : prefixed(args[2], TRUE, FALSE);
                }
                return none();
            });
        // The three material overrides differ only in which set of materials they accept, so
        // they share one handler and the completer offers that set at the value position.
        for (final MaterialCommand.Kind kind
            : MaterialCommand.Kind.values())
        {
            final String name = kind.command();
            register(name, aliases(), "/wormhole " + name + " <gate> <material>",
                new MaterialCommand(kind), false, (sender, args) ->
                {
                    if (args.length == 2)
                    {
                        return gateNames(args[1]);
                    }
                    if (args.length == 3)
                    {
                        return prefixed(args[2], kind.allowedNames().toArray(new String[0]));
                    }
                    return none();
                });
        }
        register("wooshdepth", aliases(), "/wormhole wooshdepth <gate> <depth>",
            new WooshDepthCommand(), false, (sender, args) ->
            {
                if (args.length == 2)
                {
                    return gateNames(args[1]);
                }
                if (args.length != 3)
                {
                    return none();
                }
                return prefixed(args[2], WooshDepthCommand
                    .depths().toArray(new String[0]));
            });

        // --- Transport rings --------------------------------------------------
        register("ring", aliases("rings"), "/wormhole ring <create|cancel|list|remove|edit|allow|deny|owner|build|fire>",
            new RingCommand(), false,
            SubCommands::completeRing);

        // --- Beaming ------------------------------------------------------------
        register("beam", aliases(),
            "/wormhole beam <to|list|admin|place> [...]",
            new BeamCommand(), false,
            SubCommands::completeBeam);

        // --- Server settings -------------------------------------------------
        register("shutdown_timeout", aliases("timeout"), "/wormhole shutdown_timeout <seconds>",
            new TimeoutsCommand(), false, null);
        register("activate_timeout", aliases(), "/wormhole activate_timeout <seconds>",
            new TimeoutsCommand(), false, null);
        register("cooldown", aliases(), "/wormhole cooldown <seconds> or <true|false>",
            new CooldownCommand(), false, (sender, args) ->
                args.length == 2 ? prefixed(args[1], TRUE, FALSE) : none());
        // Kept dispatchable, but it reports that build restriction is gone rather than
        // pretending to set it. See RestrictCommand.
        register("restrict", aliases(), "/wormhole restrict (removed)",
            new RestrictCommand(), false, null);

        // --- The shape people actually type --------------------------------
        // Everything above stays registered and keeps working; it is just no longer what is
        // advertised. A handful of names now cover it: the nouns that behave alike, the settings,
        // lang files, and the one thing that is none of those.
        register("gate", aliases("gates"),
            "/wormhole gate <" + String.join("|",
                GateCommand.verbs()) + ">",
            new GateCommand(), false,
            SubCommands::completeGate);
        register("mirror", aliases("mirrors"),
            "/wormhole mirror <" + String.join("|",
                MirrorCommand.verbs()) + ">",
            new MirrorCommand(), false,
            SubCommands::completeMirror);
        register("config", aliases("set"), "/wormhole config <setting|" + ConfigCommand.RELOAD + "> [value]",
            new ConfigCommand(), false, (sender, args) ->
            {
                if (args.length == 3)
                {
                    return prefixed(args[2],
                        ConfigManager.valuesFor(args[1]).toArray(new String[0]));
                }
                if (args.length != 2)
                {
                    return none();
                }
                // Completing what is in config.yml: gate-sound- has to reach
                // GATE_SOUND_KAWOOSH, or the file's own spelling completes to nothing.
                // The flag is matched as typed, since its dash is not an underscore; suggestions
                // are sorted alphabetically, so the dash puts it first.
                final String typed = (args[1] == null) ? null : args[1].replace('-', '_');
                return combine(prefixed(args[1], ConfigCommand.RELOAD),
                    prefixed(typed, ConfigManager.settingNames().toArray(new String[0])));
            });
        register("lang", aliases(), "/wormhole lang " + LangCommand.EXPORT + " [code]",
            new LangCommand(), false, (sender, args) ->
            {
                if (!CommandHandlerUtils.hasConfigPermission(sender))
                {
                    return none();
                }
                if (args.length == 2)
                {
                    return prefixed(args[1], LangCommand.EXPORT);
                }
                return ((args.length == 3) && LangCommand.EXPORT.equalsIgnoreCase(args[1]))
                    ? prefixed(args[2], LangExport.shippedLanguages().toArray(new String[0])) : none();
            });

        // --- Not advertised ---------------------------------------------------
        // Hidden below, so it never reaches help or tab completion. Self-permissioned so the
        // dispatcher does not put it behind wormhole.config, which would make an easter egg
        // that only operators could find.
        register(FREYA, aliases(), "/wormhole freya [on|off]",
            new FreyaCommand(), false, null);

        hide("list", BUILD, COMPLETE, REMOVE, REGEN, "refresh", "go", "force",
            OWNER, "idc", REDSTONE, "custom", "portalmaterial", "irismaterial",
            "lightmaterial", "wooshdepth", "shutdown_timeout", "activate_timeout",
            "cooldown", "restrict", EXPORT, FREYA);

        // idc admits the gate's owner as well as wormhole.config, and checks both itself.
        selfPermissioned("beam", "ring", "go", "list", "compass", "stats", "idc", EXPORT, FREYA);
        // gate stays admin-only, except build and preview for whoever may preview -- Build checks
        // the node itself -- and edit <gate> idc, for the same reason idc is self-permissioned.
        BY_NAME.get("gate").admitsWithoutConfig = (sender, args) -> Build.admitsWithoutConfig(sender, args)
            || GateEditCommand.admitsWithoutConfig(args);
    }

    /**
     * Completes the arguments of {@code /wormhole gate}.
     *
     * @param args
     *            the full argument array
     * @return the candidates for the argument being typed
     */
    private static List<String> completeGate(final CommandSender sender, final String[] args)
    {
        if (args.length == 2)
        {
            return prefixed(args[1],
                GateCommand.verbs()
                    .toArray(new String[0]));
        }
        final String verb = args[1].toLowerCase(Locale.ROOT);
        if ("edit".equals(verb))
        {
            return completeGateEdit(args);
        }
        if (BUILD.equals(verb))
        {
            return completeGateBuild(args);
        }
        if (PREVIEW.equals(verb))
        {
            return completeGatePreview(args);
        }
        if ("shapes".equals(verb))
        {
            return completeGateShapes(args);
        }
        if (REGENERATE.equals(verb) || REGEN.equals(verb) || "validate".equals(verb))
        {
            // Same shape as regenerate: a specific gate, or -all to sweep every one of them.
            return completeGateRegenerate(args);
        }
        if ("dial".equals(verb))
        {
            // From and to are gate names; there is no flat dial subcommand to ask, /dial being its own.
            return ((args.length == 3) || (args.length == 4)) ? gateNames(args[args.length - 1]) : none();
        }
        return completeFlatVerb(sender, args);
    }

    /**
     * Completions for a {@code gate} verb that is also a flat subcommand under the same name.
     *
     * <p>Everything left here -- {@code list}, {@code go}, {@code force}, {@code remove},
     * {@code complete}, {@code import} -- moved under {@code gate} from a name that is still
     * registered and still knows what its own arguments are. Asking it is what keeps one
     * completer per command: the fall-through this replaced offered a gate name in every one of
     * these slots, so {@code gate list} offered gates where the command wants a network, and
     * {@code gate complete} offered existing gates in the slot for a name that must be new.
     *
     * @param sender
     *            whoever is typing
     * @param args
     *            the full argument array, {@code gate} at index 0
     * @return whatever the flat command would offer for the same words
     */
    private static List<String> completeFlatVerb(final CommandSender sender, final String[] args)
    {
        final String verb = args[1].toLowerCase(Locale.ROOT);
        // create is complete's second name, accepted by the handler but not registered as a
        // subcommand of its own, so there is no entry to look up under it.
        final String flatName = CREATE.equals(verb) ? COMPLETE : verb;
        // Only the verbs gate actually dispatches. Without this, a word that happens to name
        // some other subcommand -- gate set, gate timeout -- would complete as that one, and
        // then be refused the moment it was run.
        if (!GateCommand.verbs().contains(flatName)
            && !"delete".equals(verb))
        {
            return none();
        }
        final Entry flat = BY_NAME.get(flatName);
        return flat == null ? none() : flat.completeArgs(sender, asFlatCommand(args));
    }

    /**
     * Reads a {@code gate} verb's arguments as though the verb had been typed on its own.
     *
     * <p>The mirror of {@link #asGateVerb}: one leading word is all that separates the two
     * shapes, so dropping it lets the flat entry's completer index from where it expects.
     *
     * @param args
     *            the {@code gate} form, with {@code gate} in front
     * @return the same arguments without it
     */
    private static String[] asFlatCommand(final String[] args)
    {
        return Arrays.copyOfRange(args, 1, args.length);
    }

    /**
     * Reads a standalone subcommand's arguments as though they had been typed after {@code gate}.
     *
     * <p>The older top-level names are aliases of a {@code gate} verb -- {@code /wormhole build}
     * is {@code /wormhole gate build} -- so they should complete identically rather than each
     * carrying a second copy of the same candidates. The verb completers index from
     * {@code args[1]}, so one leading word is all that separates the two shapes.
     *
     * @param args
     *            the standalone form, verb first
     * @return the same arguments with {@code gate} in front
     */
    private static String[] asGateVerb(final String[] args)
    {
        final String[] shifted = new String[args.length + 1];
        shifted[0] = "gate";
        System.arraycopy(args, 0, shifted, 1, args.length);
        return shifted;
    }

    /**
     * Completions for {@code /wormhole gate build <shape> [group]}.
     *
     * @param args
     *            the full argument array
     * @return the candidates
     */
    private static List<String> completeGateBuild(final String[] args)
    {
        if (args.length == 3)
        {
            return buildableShapeNames(args[2]);
        }
        if (args.length < 4 || (args.length > 4 && V3ShapeRegistry.getRings().isEmpty()) || args.length > 6)
        {
            return none();
        }
        final StargateShape shape = StargateShapeRegistry.getStargateShape(args[2]) != null
            ? StargateShapeRegistry.getStargateShape(args[2]) : ringNamed(args[2]);
        if (shape == null)
        {
            return none();
        }
        if (shape instanceof RingShape)
        {
            return ringBuildOptions(args, shape);
        }
        return prefixed(args[3], MaterialGroupRegistry.getGroups().stream()
            .map(MaterialGroup::getName)
            .filter(shape::acceptsMaterialGroup)
            .sorted(String.CASE_INSENSITIVE_ORDER)
            .toArray(String[]::new));
    }

    /**
     * Completions for {@code /wormhole gate preview <action> ...}: the actions, then what each takes.
     *
     * @param args
     *            the full argument array
     * @return the candidates
     */
    private static List<String> completeGatePreview(final String[] args)
    {
        if (args.length == 3)
        {
            return prefixed(args[2], Build.ACTIONS.toArray(new String[0]));
        }
        if (Build.MATERIAL.equalsIgnoreCase(args[2]))
        {
            return completeBuildMaterial(args);
        }
        if (args.length != 4)
        {
            return none();
        }
        if (Build.CLEAR.equalsIgnoreCase(args[2]))
        {
            return prefixed(args[3], Build.ALL);
        }
        if (Build.LAYER.equalsIgnoreCase(args[2]))
        {
            return prefixed(args[3], Build.NEXT, Build.ALL);
        }
        if (Build.SHARE.equalsIgnoreCase(args[2]))
        {
            // No player's name starts with a dash.
            return args[3].startsWith("-") ? prefixed(args[3], Build.ALL) : playerNames(args[3]);
        }
        return none();
    }

    /**
     * Completions for {@code gate preview material <group>|-<role> <block>}: the groups and roles, then
     * block names once something has been typed, since every block at once is not a list anybody reads.
     *
     * @param args
     *            the full argument array
     * @return the candidates
     */
    private static List<String> completeBuildMaterial(final String[] args)
    {
        if (args.length == 4)
        {
            final List<String> out = new ArrayList<>(prefixed(args[3], MaterialGroupRegistry
                .getGroups().stream().map(MaterialGroup::getName)
                .sorted(String.CASE_INSENSITIVE_ORDER).toArray(String[]::new)));
            // Roles with their dash, so an option is never offered looking like a group's name.
            out.addAll(prefixed(args[3], Arrays.stream(GateBlueprint.Role.values())
                .map(GateBlueprint.Role::option).toArray(String[]::new)));
            return out;
        }
        if ((args.length != 5) || args[4].isEmpty()
            || (GateBlueprint.Role.named(args[3]) == null))
        {
            return none();
        }
        return prefixed(args[4], Arrays.stream(Material.values())
            .filter(material -> !material.name().startsWith("LEGACY_")
                && MaterialUtils.isBlockOrUnknown(material))
            .map(material -> material.name().toLowerCase(Locale.ROOT)).toArray(String[]::new));
    }

    /**
     * Completions for {@code /wormhole gate edit <gate> <field> [value]}.
     *
     * @param args
     *            the full argument array
     * @return the candidates
     */
    private static List<String> completeGateEdit(final String[] args)
    {
        if (args.length == 3)
        {
            return gateNames(args[2]);
        }
        if (args.length == 4)
        {
            return prefixed(args[3],
                GateEditCommand.fieldNames()
                    .toArray(new String[0]));
        }
        if (args.length == 5)
        {
            return completeGateEditValue(args[3].toLowerCase(Locale.ROOT), args[4]);
        }
        return none();
    }

    /**
     * The value slot of {@code gate edit}, whose candidates depend on the field named.
     *
     * <p>Offering a block material where a true/false belongs, or the other way round, is
     * offering the player a mistake the command is about to refuse. Fields with nothing
     * worth guessing at -- a gate's new name, say -- offer nothing.
     *
     * @param field
     *            the field being edited, lower-cased
     * @param typed
     *            what has been typed in the value slot
     * @return the candidates
     */
    private static List<String> completeGateEditValue(final String field, final String typed)
    {
        if ("group".equals(field))
        {
            final List<String> groups = new ArrayList<>(
                GateEditCommand.groupNames());
            groups.add(CLEAR);
            return prefixed(typed, groups.toArray(new String[0]));
        }
        if (REDSTONE.equals(field))
        {
            return prefixed(typed, TRUE, FALSE);
        }
        if ("idc".equals(field))
        {
            return prefixed(typed, CLEAR);
        }
        if ("iris-animation".equals(field))
        {
            return prefixed(typed,
                GateEditCommand.irisAnimationNames().toArray(new String[0]));
        }
        if ("spin".equals(field))
        {
            return prefixed(typed,
                GateEditCommand.spinNames().toArray(new String[0]));
        }
        if ("cost".equals(field))
        {
            return prefixed(typed, GateEditCommand.costNames().toArray(new String[0]));
        }
        if ("portal".equals(field) || "iris".equals(field) || LIGHT.equals(field))
        {
            return materialNames(typed, false);
        }
        return none();
    }

    /**
     * Completions for {@code /wormhole mirror <verb> [name] ...}.
     *
     * <p>{@code create} is not completed from existing mirrors: naming a new one is the common
     * case, and offering the existing names there would invite rebinding one by accident.
     * {@code remove} names a mirror that already exists, and {@code set} names one and then what
     * to change about it.
     *
     * @param args
     *            the full argument array
     * @return the candidates
     */
    private static List<String> completeMirror(final CommandSender sender, final String[] args)
    {
        if (args.length == 2)
        {
            // debug is left out of the usage line, and offered here only to whoever may run it.
            final String[] verbs = MirrorCommand.verbs();
            return prefixed(args[1], CommandHandlerUtils.hasConfigPermission(sender)
                ? both(verbs, new String[] { DEBUG }) : verbs);
        }
        final String verb = (args.length > 1) ? args[1].toLowerCase(Locale.ROOT) : "";
        if (DEBUG.equals(verb))
        {
            return completeMirrorDebug(sender, args);
        }
        if (SET.equals(verb))
        {
            return completeMirrorSet(args);
        }
        // remove is named rather than every other verb excluded. Falling through meant a verb
        // nobody has -- a typo, most likely -- still offered the mirror names, which reads as
        // though the typo were a real command; create and list offer nothing on purpose.
        if (REMOVE.equals(verb) && (args.length == 3))
        {
            return prefixed(args[2], mirrorNames());
        }
        // The world of create's coordinate form, for the console and command blocks.
        if (CREATE.equals(verb) && (args.length == 4))
        {
            return worldNames(args[3]);
        }
        return none();
    }

    /** The mirror verb that changes one thing a mirror has. */
    private static final String SET = "set";

    /**
     * Completions for {@code /wormhole mirror set [name] <property> ...}.
     *
     * <p>The third word is a name or a property, and is offered both, since a property there is
     * how the banner being looked at is meant. After that the words are put back in the shape
     * the property had as a verb of its own, and completed as that.
     *
     * @param args
     *            the full argument array
     * @return the candidates
     */
    private static List<String> completeMirrorSet(final String[] args)
    {
        final String[] properties = MirrorCommand.properties();
        if (args.length < 3)
        {
            return none();
        }
        if (args.length == 3)
        {
            return prefixed(args[2], both(mirrorNames(), properties));
        }
        final boolean propertyFirst = isOneOf(args[2], properties);
        final int at = propertyFirst ? 2 : 3;
        if (!propertyFirst && (args.length == 4))
        {
            return prefixed(args[3], properties);
        }
        if ((args.length <= at) || !isOneOf(args[at], properties))
        {
            return none();
        }
        final List<String> asVerb = new ArrayList<>();
        asVerb.add(args[0]);
        asVerb.add(args[at].toLowerCase(Locale.ROOT).substring(1));
        if (!propertyFirst)
        {
            asVerb.add(args[2]);
        }
        asVerb.addAll(Arrays.asList(args).subList(at + 1, args.length));
        return completeMirrorProperty(asVerb.toArray(new String[0]));
    }

    /** Whether a word is one of a list, whatever its case. */
    private static boolean isOneOf(final String word, final String[] words)
    {
        return Arrays.stream(words).anyMatch(word::equalsIgnoreCase);
    }

    /**
     * Completions for one of set's properties, in the shape {@code mirror <property> [name] ...}.
     *
     * @param args
     *            the property in the verb's place, and its words after it
     * @return the candidates
     */
    private static List<String> completeMirrorProperty(final String[] args)
    {
        final String property = args[1];
        final boolean stamp = "stamp".equals(property);
        if (args.length == 3)
        {
            // And what the property takes instead of a name. start and stamp act on the
            // banner being looked at when no name is given, so the third word can be the setting
            // or the look -- a completion offering only names would hide that the name is
            // optional at all.
            return prefixed(args[2],
                both(mirrorNames(), stamp ? presetNames() : settingsFor(property)));
        }
        // Presets, not mirrors, and the empty offer is the point: leaving it blank is what
        // makes stamp read the far side rather than apply a look somebody picked.
        if (args.length == 4)
        {
            return prefixed(args[3], stamp ? presetNames() : settingsFor(property));
        }
        return none();
    }

    /** The mirror verb for what a window draws from; not in the usage line. */
    private static final String DEBUG = "debug";

    /** What {@code mirror debug} takes on its own, or after a name: all and full take one. */
    private static final String[] DEBUG_SWITCHES = { "-all", "-full", "-off", "-on", "-views" };

    /**
     * Completions for {@code /wormhole mirror debug [name] [-all|-full]} and {@code debug -off|-on}.
     *
     * @param sender
     *            whoever is typing; offered nothing without {@code wormhole.config}
     * @param args
     *            the full argument array
     * @return the candidates
     */
    private static List<String> completeMirrorDebug(final CommandSender sender, final String[] args)
    {
        if (!CommandHandlerUtils.hasConfigPermission(sender))
        {
            return none();
        }
        if (args.length == 3)
        {
            return prefixed(args[2], both(mirrorNames(), DEBUG_SWITCHES));
        }
        final boolean afterName = (args.length == 4)
            && Arrays.stream(DEBUG_SWITCHES).noneMatch(word -> word.equalsIgnoreCase(args[2]));
        return afterName ? prefixed(args[3], "-all", "-full") : none();
    }

    /**
     * Two candidate lists as one, for a word that can be either.
     *
     * @param first
     *            the names offered first, which is where a completion's reader starts
     * @param second
     *            what the verb takes in place of a name
     * @return every candidate
     */
    private static String[] both(final String[] first, final String[] second)
    {
        final String[] all = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, all, first.length, second.length);
        return all;
    }

    /** @return every look stamp will apply by name */
    private static String[] presetNames()
    {
        return MirrorPresetRegistry.names();
    }

    /**
     * What the last word can be, for the properties that take a setting.
     *
     * @param verb
     *            the property typed
     * @return the values it accepts, or nothing
     */
    private static String[] settingsFor(final String verb)
    {
        if ("start".equals(verb))
        {
            return both(mirrorNames(), new String[] { "-none" });
        }
        if ("follow".equals(verb) || "hidden".equals(verb) || "private".equals(verb))
        {
            return new String[] { "on", "off" };
        }
        if ("group".equals(verb))
        {
            return both(groupNames(), new String[] { "-none" });
        }
        return new String[0];
    }

    /** @return every group a mirror is in, once each however its case was typed, as first spelled */
    private static String[] groupNames()
    {
        final Map<String, String> groups = new LinkedHashMap<>();
        MirrorManager.all().stream()
            .map(mirror -> mirror.access().group())
            .filter(Objects::nonNull)
            .forEach(group -> groups.putIfAbsent(group.toLowerCase(Locale.ROOT), group));
        return groups.values().toArray(new String[0]);
    }

    /** @return every registered mirror's name */
    private static String[] mirrorNames()
    {
        return MirrorManager.all().stream()
            .map(QuantumMirror::name)
            .toArray(String[]::new);
    }

    /**
     * Completions for {@code /wormhole gate shapes <reload|validate> [shape]}.
     *
     * @param args
     *            the full argument array
     * @return the candidates
     */
    private static List<String> completeGateShapes(final String[] args)
    {
        if (args.length == 3)
        {
            return prefixed(args[2], "reload", "validate", "enable", "disable");
        }
        // Completes from names already loaded -- a brand new file not loaded yet has to be
        // typed out in full, the same limit gate build's own completion already has.
        return args.length == 4 ? shapeNames(args[3]) : none();
    }

    /**
     * Completions for {@code /wormhole gate regenerate <gate|-all>} and
     * {@code /wormhole gate validate <gate|-all>} -- both take exactly one gate name, or
     * {@code -all} to sweep every gate on the server in one pass.
     *
     * @param args
     *            the full argument array
     * @return the candidates
     */
    private static List<String> completeGateRegenerate(final String[] args)
    {
        final String verb = args[1].toLowerCase(Locale.ROOT);
        final boolean regenerate = REGENERATE.equals(verb) || REGEN.equals(verb);
        if (args.length == 3)
        {
            final List<String> out = new ArrayList<>(gateNames(args[2]));
            out.addAll(prefixed(args[2], "-all"));
            if (regenerate)
            {
                // With no gate named, regenerate waits for a DHD click; -water rides along.
                out.addAll(prefixed(args[2], "-water"));
            }
            return out;
        }
        // Regenerate alone takes a shape, for a gate recorded under the wrong one, -fill and -water.
        if (!regenerate)
        {
            return none();
        }
        final String previous = args[args.length - 2];
        if ("-shape".equalsIgnoreCase(previous))
        {
            return buildableShapeNames(args[args.length - 1]);
        }
        final String[] flags = Stream.of("-shape", "-fill", "-water")
            .filter(flag -> Arrays.stream(args).noneMatch(flag::equalsIgnoreCase))
            .toArray(String[]::new);
        return prefixed(args[args.length - 1], flags);
    }

    /**
     * Marks the named subcommands as kept-working but unadvertised.
     *
     * @param names
     *            the legacy names
     */
    private static void hide(final String... names)
    {
        for (final String name : names)
        {
            final Entry e = BY_NAME.get(name);
            if (e != null)
            {
                e.hidden = true;
            }
        }
    }

    /**
     * Marks the named subcommands as doing their own permission checking.
     *
     * <p>Written as an explicit opt-in list rather than inferred: forgetting to mark a new
     * subcommand leaves it behind {@code wormhole.config}, which is the safe way to be wrong.
     *
     * @param names
     *            the self-permissioned names
     */
    private static void selfPermissioned(final String... names)
    {
        for (final String name : names)
        {
            final Entry e = BY_NAME.get(name);
            if (e != null)
            {
                e.checksOwnPermissions = true;
            }
        }
    }

    private static void register(final String name, final List<String> aliases, final String usage,
        final Object handler, final boolean dropSubcommandArg, final ArgCompleter completer)
    {
        final SubCommand adapted = handler instanceof SubCommand sub
            ? sub
            : adapt((CommandExecutor) handler);
        final Entry entry = new Entry(name, aliases, usage, adapted, dropSubcommandArg, completer);
        ORDERED.add(entry);
        BY_NAME.put(name, entry);
        for (final String alias : aliases)
        {
            BY_NAME.put(alias, entry);
        }
    }

    /**
     * Wraps a legacy {@link org.bukkit.command.CommandExecutor} as a {@link SubCommand}.
     * These were written when each was its own top-level command; consolidating them under
     * {@code /wormhole} left the classes usable as-is.
     */
    private static SubCommand adapt(final CommandExecutor executor)
    {
        return (sender, args) -> executor.onCommand(sender, null, "wormhole", args);
    }

    private static List<String> aliases(final String... names)
    {
        return Collections.unmodifiableList(Arrays.asList(names));
    }

    // -----------------------------------------------------------------------
    // Lookup
    // -----------------------------------------------------------------------

    /**
     * Finds a subcommand by name or alias.
     *
     * @param name
     *            the typed subcommand, case-insensitive
     * @return the entry, or null if there is no such subcommand
     */
    public static Entry find(final String name)
    {
        return name == null ? null : BY_NAME.get(name.toLowerCase(Locale.ROOT));
    }

    /** @return every subcommand, in the order declared above */
    public static Collection<Entry> all()
    {
        return Collections.unmodifiableList(ORDERED);
    }

    /** @return canonical subcommand names matching the given prefix, for tab completion */
    public static List<String> namesMatching(final String prefix)
    {
        final String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return ORDERED.stream()
            .filter(e -> !e.isHidden() && e.getName().startsWith(p))
            .map(Entry::getName)
            .collect(Collectors.toCollection(ArrayList::new));
    }

    /**
     * The help message's command list, optionally narrowed to the subcommands that carry
     * their own nodes -- everything a player without {@code wormhole.config} is not refused
     * by the dispatcher for. It is a filter on the registry, not on the sender: whether they
     * hold {@code wormhole.beam.use} is the beam handler's question, asked when they run it.
     * Listing the admin subcommands to someone the dispatcher will refuse outright is noise,
     * and tells them the server's layout besides.
     *
     * @param selfPermissionedOnly
     *            true to list only the subcommands that check their own permissions
     * @return a comma-separated list of subcommand names
     */
    public static String nameList(final boolean selfPermissionedOnly)
    {
        final StringBuilder sb = new StringBuilder();
        for (final Entry e : ORDERED)
        {
            if (e.isHidden() || (selfPermissionedOnly && !e.checksOwnPermissions()))
            {
                continue;
            }
            if (!sb.isEmpty())
            {
                sb.append(", ");
            }
            sb.append(e.getName());
        }
        return sb.toString();
    }

    // -----------------------------------------------------------------------
    // Completion helpers
    // -----------------------------------------------------------------------

    private static List<String> none()
    {
        return Collections.emptyList();
    }

    private static List<String> combine(final List<String> first, final List<String> second)
    {
        final List<String> out = new ArrayList<>(first);
        out.addAll(second);
        return out;
    }

    private static List<String> prefixed(final String typed, final String... candidates)
    {
        final String p = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        return Arrays.stream(candidates)
            .filter(c -> c.toLowerCase(Locale.ROOT).startsWith(p))
            .collect(Collectors.toCollection(ArrayList::new));
    }

    /** The steps {@code /wormhole ring preview} understands, and the fields it tries a value on. */
    private static final String[] PREVIEW_STEPS = { "odd", "even", "deploy", LIGHT, "collapse", "cycle", "ring", FLASH, STYLE, "-save", CLEAR };

    /** The fields {@code /wormhole ring preview} takes a value for. */
    private static final String[] PREVIEW_TRIALS = { "ring", LIGHT, FLASH, STYLE };

    /** The fields {@code /wormhole ring edit} understands. */
    private static final String[] RING_FIELDS = { "ring", LIGHT, FLASH, "built", "name", "access", STYLE, "reset" };

    /**
     * Completions after {@code /wormhole ring preview}.
     *
     * <p>The steps, straight after the verb or after an id, which is not offered for the reason
     * edit's are not. A field to try is followed by its value, and nothing else is followed by
     * anything.
     *
     * @param args
     *            the full argument array, {@code ring} at index 0
     * @return the candidates
     */
    private static List<String> completePreview(final String[] args)
    {
        final String typed = args[args.length - 1];
        final boolean valueGoesHere = (args.length > 3) && (args.length < 6)
            && Arrays.asList(PREVIEW_TRIALS).contains(args[args.length - 2].toLowerCase(Locale.ROOT));
        if (valueGoesHere)
        {
            return ringFieldValues(args[args.length - 2], typed);
        }
        final boolean stepGoesHere = (args.length == 3)
            || ((args.length == 4) && !Arrays.asList(PREVIEW_STEPS).contains(args[2].toLowerCase(Locale.ROOT)));
        return stepGoesHere ? prefixed(typed, PREVIEW_STEPS) : none();
    }

    /**
     * Completions for {@code /wormhole ring}.
     *
     * <p>{@code edit} comes in two forms — with a pair id and without — so the field can be
     * at either of two positions and the value at either of two more. Rather than guess from
     * the argument count alone, this looks at whether the word before the one being typed is
     * a field name, which tells the two forms apart wherever they are.
     *
     * @param args
     *            the full argument array, {@code ring} at index 0
     * @return the candidates
     */
    private static List<String> completeRing(final CommandSender sender, final String[] args)
    {
        final boolean admin = !(sender instanceof Player player)
            || RingPermissions.has(player,
                RingPermissions.ADMIN);
        if (args.length == 2)
        {
            // build and fire are offered only to whoever may run them.
            final String[] verbs = { CREATE, "cancel", "list", REMOVE, "edit", PREVIEW, "allow", "deny", OWNER };
            return prefixed(args[1], admin ? both(verbs, new String[] { BUILD, "fire" }) : verbs);
        }
        if (BUILD.equalsIgnoreCase(args[1]) && admin && (args.length == 3))
        {
            return worldNames(args[2]);
        }
        if (PREVIEW.equalsIgnoreCase(args[1]))
        {
            return completePreview(args);
        }
        if (!"edit".equalsIgnoreCase(args[1]))
        {
            return none();
        }
        // Typing the word straight after "edit": either a field, or an id with the field
        // still to come. Ids are still not offered: the completer is told who is asking now,
        // but a pair is not addressed by its owner -- an id names a pair anywhere on the
        // server, so completing them would list pairs that are none of the asker's business.
        if (args.length == 3)
        {
            return prefixed(args[2], RING_FIELDS);
        }
        // Otherwise the previous word decides: a field means a value goes here, and anything
        // else means that word was an id and the field goes here instead.
        final String previous = args[args.length - 2];
        final String typed = args[args.length - 1];
        return isRingField(previous) ? ringFieldValues(previous, typed) : prefixed(typed, RING_FIELDS);
    }

    /**
     * Completions for {@code /wormhole beam}.
     *
     * @param args
     *            the full argument array, {@code beam} at index 0
     * @return the candidates
     */
    private static List<String> completeBeam(final CommandSender sender, final String[] args)
    {
        if (args.length == 2)
        {
            return prefixed(args[1], "to", "list", "admin", "place");
        }
        final String noun = args[1].toLowerCase(Locale.ROOT);
        if ("to".equals(noun))
        {
            // Public destinations and the asking player's own places, which is exactly what
            // "beam to" resolves -- places first, then public. Offering only the public half
            // meant a player could travel to a place they could not tab-complete.
            return args.length == 3 ? travelBeamNames(sender, args[2]) : none();
        }
        if ("admin".equals(noun))
        {
            return completeBeamAdmin(args);
        }
        if ("place".equals(noun))
        {
            return args.length == 3 ? prefixed(args[2], "list", "set", REMOVE) : none();
        }
        return none();
    }

    /**
     * Completions for {@code /wormhole beam admin <action> ...}.
     *
     * @param args
     *            the full argument array, {@code beam} at index 0
     * @return the candidates
     */
    private static List<String> completeBeamAdmin(final String[] args)
    {
        if (args.length == 3)
        {
            return prefixed(args[2], "set", REMOVE, "cost", "goto", "send");
        }
        final String action = args[2].toLowerCase(Locale.ROOT);
        if (args.length == 4)
        {
            return beamAdminFirstArgument(action, args[3]);
        }
        if (args.length == 5)
        {
            if ("cost".equals(action))
            {
                return prefixed(args[4], "-default");
            }
            // send's destination, one token in -- same shape as goto's first argument.
            if ("send".equals(action))
            {
                return playerOrDestinationNames(args[4]);
            }
        }
        return beamAdminWorldSlot(action, args);
    }

    /**
     * The one word directly after an admin action.
     *
     * @param action
     *            the admin action, lower-cased
     * @param typed
     *            what has been typed in that slot
     * @return the candidates
     */
    private static List<String> beamAdminFirstArgument(final String action, final String typed)
    {
        if (REMOVE.equals(action) || "cost".equals(action))
        {
            return publicBeamNames(typed);
        }
        // goto's only argument is a destination: a player, a public destination name, or the
        // first of three coordinates -- coordinates would not match a name prefix anyway, so
        // offering names here does no harm on the numeric path.
        if ("goto".equals(action))
        {
            return playerOrDestinationNames(typed);
        }
        // send's first argument is different in kind: the player being *moved*, who has to be
        // an actual online player. A destination name would be meaningless in this slot, so
        // only players are offered.
        if ("send".equals(action))
        {
            return playerNames(typed);
        }
        return none();
    }

    /**
     * The trailing {@code [world]} slot after a full set of raw coordinates.
     *
     * <p>goto's sits one token earlier than send's, since send has an extra token -- the
     * player being moved -- ahead of its own destination. Offered on position alone rather
     * than only once the earlier tokens are confirmed numeric: the same lightweight approach
     * completion already takes everywhere else here, not a full parse of what was typed.
     *
     * @param action
     *            the admin action, lower-cased
     * @param args
     *            the full argument array
     * @return the world names, or nothing if this is not that slot
     */
    private static List<String> beamAdminWorldSlot(final String action, final String[] args)
    {
        if ("goto".equals(action) && (args.length == 7))
        {
            return worldNames(args[6]);
        }
        if ("send".equals(action) && (args.length == 8))
        {
            return worldNames(args[7]);
        }
        return none();
    }

    /**
     * Online player names matching what has been typed, for {@code beam admin goto}/{@code
     * send}. A player's own places are still not offered anywhere, same limitation as {@code
     * to} above, but a target player's name is nobody's secret in the same way.
     *
     * @param typed what has been typed so far
     * @return the matching online player names
     */
    private static List<String> playerNames(final String typed)
    {
        final String p = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        final List<String> out = new ArrayList<>();
        for (final Player player : Bukkit.getOnlinePlayers())
        {
            final String name = player.getName();
            if (name.toLowerCase(Locale.ROOT).startsWith(p))
            {
                out.add(name);
            }
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /**
     * Online player names and public destination names together, for the one argument slot
     * that genuinely accepts either: {@code goto}'s destination, and {@code send}'s.
     *
     * <p>Deliberately not the slot naming the player {@code send} is moving -- that one has
     * to be a real online player, and offering destination names there would suggest a
     * command that does not exist.
     *
     * <p>A public destination sharing a name with an online player is offered once, not
     * twice: the resolver checks players first, so the completion would be describing two
     * different outcomes with one identical string. Sorted together so the list does not
     * betray which kind a given name is -- by the time it matters, the resolver has already
     * decided.
     *
     * @param typed what has been typed so far
     * @return the matching names, players and public destinations combined
     */
    private static List<String> playerOrDestinationNames(final String typed)
    {
        final List<String> out = playerNames(typed);
        for (final String name : publicBeamNames(typed))
        {
            boolean already = false;
            for (final String existing : out)
            {
                // Case-insensitively: the destination list is keyed lowercase, so "Spawn" and
                // "spawn" are one destination, and a player differing only in case from one
                // would still resolve to the player either way.
                if (existing.equalsIgnoreCase(name))
                {
                    already = true;
                    break;
                }
            }
            if (!already)
            {
                out.add(name);
            }
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /**
     * Loaded world names matching what has been typed, for the trailing {@code [world]} slot
     * on {@code beam admin goto}/{@code send}'s raw-coordinate form.
     *
     * @param typed what has been typed so far
     * @return the matching loaded world names
     */
    private static List<String> worldNames(final String typed)
    {
        final String p = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        final List<String> out = new ArrayList<>();
        for (final World world : Bukkit.getWorlds())
        {
            final String name = world.getName();
            if (name.toLowerCase(Locale.ROOT).startsWith(p))
            {
                out.add(name);
            }
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /**
     * Public destinations plus, when a player is asking, their own places.
     *
     * <p>What {@code BeamTravel.travelTo} accepts: it looks a name up in the asking player's
     * places first and falls back to the public list, so completion that offered only the
     * public half was hiding half of what the command would have taken. A place shadows a
     * public destination of the same name there, so a shared name is offered once.
     *
     * @param sender
     *            who is completing; a console has no places
     * @param typed
     *            what has been typed in that slot
     * @return the matching names
     */
    private static List<String> travelBeamNames(final CommandSender sender, final String typed)
    {
        final List<String> out = publicBeamNames(typed);
        if (!(sender instanceof Player player))
        {
            return out;
        }
        final String p = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        for (final BeamDestination place
            : BeamManager.getPlaces(player.getUniqueId()))
        {
            final String name = place.name();
            if (!name.toLowerCase(Locale.ROOT).startsWith(p))
            {
                continue;
            }
            // Replaced rather than skipped when the names match case-insensitively: travelTo
            // resolves this name to the place, so the place's own spelling is what belongs
            // under the cursor.
            int shadowed = -1;
            for (int i = 0; i < out.size(); i++)
            {
                if (out.get(i).equalsIgnoreCase(name))
                {
                    shadowed = i;
                    break;
                }
            }
            if (shadowed < 0)
            {
                out.add(name);
            }
            else
            {
                out.set(shadowed, name);
            }
        }
        return out;
    }

    private static List<String> publicBeamNames(final String typed)
    {
        final String p = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        return BeamManager.getAllPublicDestinations().stream()
            .map(BeamDestination::name)
            .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(p))
            .collect(Collectors.toCollection(ArrayList::new));
    }

    /**
     * Whether a word is one of the editable fields.
     *
     * @param word
     *            the word to test
     * @return true if it names a field
     */
    private static boolean isRingField(final String word)
    {
        for (final String field : RING_FIELDS)
        {
            if (field.equalsIgnoreCase(word))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * What can go in a given field.
     *
     * <p>The material fields are the reason this exists. There are around sixty slabs and
     * several hundred blocks in the game, and nobody remembers how {@code polished_deepslate}
     * is spelled — so the ring field offers only what it will actually accept, and the light
     * field offers anything placeable.
     *
     * @param field
     *            which field is being set
     * @param typed
     *            what has been typed of the value so far
     * @return the candidates
     */
    private static List<String> ringFieldValues(final String field, final String typed)
    {
        if ("access".equalsIgnoreCase(field))
        {
            return prefixed(typed, "public", "private");
        }
        if (STYLE.equalsIgnoreCase(field))
        {
            return prefixed(typed, "fast", "slow", "concurrent", "sequential");
        }
        if ("ring".equalsIgnoreCase(field) || "built".equalsIgnoreCase(field))
        {
            // Only slabs, because only a slab can move half a block at a time, which is the
            // whole of the rise animation. Offering anything else would be offering something
            // the command is about to refuse. built shares the constraint: it names the same
            // kind of slab, just recorded rather than currently worn.
            return materialNames(typed, true);
        }
        if (LIGHT.equalsIgnoreCase(field) || FLASH.equalsIgnoreCase(field))
        {
            // Solid blocks that read as glowing. Offering all several hundred blocks was a
            // list nobody could use, and most of them look wrong set into a floor.
            return glowingNames(typed);
        }
        // A name is whatever the player wants, and reset takes no value at all.
        return none();
    }

    /**
     * Glowing block names matching what has been typed.
     *
     * @param typed
     *            what has been typed so far
     * @return the matching names, lower case
     */
    private static List<String> glowingNames(final String typed)
    {
        final String p = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        final List<String> out = new ArrayList<>();
        for (final Material material
            : Ring.glowingMaterials())
        {
            final String name = material.name().toLowerCase(Locale.ROOT);
            if (name.startsWith(p))
            {
                out.add(name);
            }
        }
        out.sort(null);
        return out;
    }

    /**
     * Material names matching what has been typed.
     *
     * @param typed
     *            what has been typed so far
     * @param slabsOnly
     *            true to offer only slabs
     * @return the matching material names, lower case
     */
    private static List<String> materialNames(final String typed, final boolean slabsOnly)
    {
        final String p = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        final List<String> out = new ArrayList<>();
        for (final Material material : Material.values())
        {
            final String name = material.name().toLowerCase(Locale.ROOT);
            if (worthOffering(material, slabsOnly) && name.startsWith(p))
            {
                out.add(name);
            }
        }
        out.sort(null);
        return out;
    }

    /**
     * Whether a material is worth putting in front of somebody typing.
     *
     * <p>Legacy materials are duplicates of real ones under old names, and offering them
     * would double the list with things nobody should be typing.
     *
     * @param material
     *            the material to consider
     * @param slabsOnly
     *            true when only what can make a ring should be offered
     * @return true if it should appear in the completions
     */
    private static boolean worthOffering(final Material material, final boolean slabsOnly)
    {
        // Every API from 1.19.4 to 26.3 sets isLegacy() from exactly this prefix; Spigot deprecates
        // isLegacy() and both deprecate LEGACY_PREFIX. LEGACY_ names are ones nothing accepts.
        if (material.name().startsWith("LEGACY_")
            || !MaterialUtils.isBlockOrUnknown(material))
        {
            return false;
        }
        return !slabsOnly || Ring.isUsableAsRing(material);
    }

    /**
     * Completes the name of a gate shape.
     *
     * <p>{@code build} never offered these, which meant the one argument it takes had to be
     * remembered or read out of the shapes directory.
     *
     * @param typed
     *            what has been typed so far
     * @return the matching shape names
     */
    private static List<String> shapeNames(final String typed)
    {
        return shapeNames(typed, false);
    }

    /** {@link #shapeNames} without the shapes an admin turned off, for the commands that build. */
    private static List<String> buildableShapeNames(final String typed)
    {
        return shapeNames(typed, true);
    }

    /** The ring a build word names, or the ring an old paired name stands for; null if neither is loaded. */
    private static RingShape ringNamed(final String word)
    {
        final RingShape own = V3ShapeRegistry.getRings().get(word);
        if (own != null)
        {
            return own;
        }
        final ShapeAliases.Alias alias = ShapeAliases.expand(word).alias();
        return (alias == null) ? null : V3ShapeRegistry.getRings().get(alias.ring());
    }

    /** After a ring: a group, {@code dhd=<type>} and {@code dhd-distance=}, whichever are not typed yet. */
    private static List<String> ringBuildOptions(final String[] args, final StargateShape ring)
    {
        final List<String> offered = new ArrayList<>(MaterialGroupRegistry.getGroups().stream()
            .map(MaterialGroup::getName)
            .filter(ring::acceptsMaterialGroup)
            .sorted(String.CASE_INSENSITIVE_ORDER).toList());
        final boolean alias = ShapeAliases.resolve(args[2]).isPresent() && !V3ShapeRegistry.getRings().containsKey(args[2]);
        final List<String> typed = Arrays.asList(args).subList(3, args.length - 1);
        if (!alias && typed.stream().noneMatch(w -> w.toLowerCase(Locale.ROOT).startsWith(BuildChoice.DHD_OPTION)))
        {
            V3ShapeRegistry.getDhds().keySet().stream().sorted().forEach(type -> offered.add(BuildChoice.DHD_OPTION + type));
        }
        if (typed.stream().noneMatch(w -> w.toLowerCase(Locale.ROOT).startsWith(BuildChoice.DISTANCE_OPTION)))
        {
            offered.add(BuildChoice.DISTANCE_OPTION);
        }
        return prefixed(args[args.length - 1], offered.toArray(new String[0]));
    }

    private static List<String> shapeNames(final String typed, final boolean buildableOnly)
    {
        final String p = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        // Rings are shapes a server turns off and builds; the old paired names are only ever built.
        final Stream<String> rings = buildableOnly
            ? Stream.concat(V3ShapeRegistry.getRings().keySet().stream(), ShapeAliases.names().stream()
                .filter(name -> ShapeAliases.expand(name).alias() != null))
            : Stream.concat(V3ShapeRegistry.getRings().keySet().stream(), ShapeAliases.names().stream());
        return Stream.concat(StargateShapeRegistry.getStargateShapes().keySet().stream(), rings).distinct()
            .filter(name -> !buildableOnly || isBuildable(name))
            .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(p))
            .sorted()
            .collect(Collectors.toCollection(ArrayList::new));
    }

    /**
     * Whether a build word is on offer: an old paired name that has become a ring and a DHD type
     * follows its ring's switch, anything else follows its own. The ring's switch is not asked for a
     * name that is no alias here, since a v2 shape of the same name is still a shape of its own.
     */
    private static boolean isBuildable(final String name)
    {
        final ShapeAliases.Alias alias = ShapeAliases.expand(name).alias();
        return (alias == null) ? StargateShapeRegistry.isEnabled(name)
            : StargateShapeRegistry.isEnabled(alias.ring()) && StargateShapeRegistry.isEnabled(name);
    }

    private static List<String> gateNames(final String typed)
    {
        return gateNames(StargateManager.getAllGatesUnsorted(), typed);
    }

    /** The gate names a sender may be offered, as {@link CommandUtilities#gatesToComplete} narrows them. */
    private static List<String> gateNames(final CommandSender sender, final String typed)
    {
        return gateNames(CommandUtilities.gatesToComplete(sender), typed);
    }

    private static List<String> gateNames(final Collection<Stargate> gates, final String typed)
    {
        final String p = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        final List<String> out = new ArrayList<>();
        for (final Stargate g : gates)
        {
            final String name = g.getGateName();
            if (name != null && name.toLowerCase(Locale.ROOT).startsWith(p))
            {
                out.add(name);
            }
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /** Completes {@code list}: networks and the keywords the sender may use, then an online player after owner. */
    private static List<String> completeList(final CommandSender sender, final String[] args)
    {
        if (args.length == 3)
        {
            return OWNER.equalsIgnoreCase(args[1]) ? playerNames(args[2]) : none();
        }
        if (args.length != 2)
        {
            return none();
        }
        final List<String> out = networkNames(args[1]);
        final boolean mayList = !(sender instanceof Player player)
            || WXPermissions.checkWXPermissions(player, PermissionType.LIST);
        if (mayList || sender.hasPermission(WXList.MINE))
        {
            out.addAll(prefixed(args[1], "mine"));
        }
        if (mayList || sender.hasPermission(WXList.OWNER))
        {
            out.addAll(prefixed(args[1], OWNER));
        }
        if (mayList)
        {
            out.addAll(prefixed(args[1], "top"));
        }
        return out;
    }

    private static List<String> networkNames(final String typed)
    {
        final String p = typed == null ? "" : typed.toLowerCase(Locale.ROOT);
        final LinkedHashSet<String> nets = new LinkedHashSet<>();
        nets.add("Public");
        for (final Stargate g : StargateManager.getAllGatesUnsorted())
        {
            if (g.getGateNetwork() != null)
            {
                nets.add(g.getGateNetwork().getNetworkName());
            }
        }
        return nets.stream()
            .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(p))
            .collect(Collectors.toCollection(ArrayList::new));
    }
}
