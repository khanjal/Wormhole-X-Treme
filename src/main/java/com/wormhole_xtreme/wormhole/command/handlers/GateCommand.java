package com.wormhole_xtreme.wormhole.command.handlers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.bukkit.command.CommandSender;

import com.wormhole_xtreme.wormhole.command.Build;
import com.wormhole_xtreme.wormhole.command.Complete;
import com.wormhole_xtreme.wormhole.command.Force;
import com.wormhole_xtreme.wormhole.command.Go;
import com.wormhole_xtreme.wormhole.command.Refresh;
import com.wormhole_xtreme.wormhole.command.SubCommand;
import com.wormhole_xtreme.wormhole.command.WXList;
import com.wormhole_xtreme.wormhole.command.WXRemove;
import com.wormhole_xtreme.wormhole.command.CommandHandlerUtils;
import com.wormhole_xtreme.wormhole.model.BuildChoice;
import com.wormhole_xtreme.wormhole.model.LegacyDatabaseImporter;
import com.wormhole_xtreme.wormhole.model.V3ShapeRegistry;
import com.wormhole_xtreme.wormhole.utils.ChatText;
import com.wormhole_xtreme.wormhole.utils.Messages;

/**
 * Everything you do to a gate, under one name.
 *
 * <p>Gates had fifteen top-level commands while the rings had one with verbs under it. This
 * is the gates catching up: {@code /wormhole gate <verb>} reads the same way
 * {@code /wormhole ring <verb>} already did, and a new gate verb costs a line here instead
 * of another name at the top level.
 *
 * <p>Every verb hands straight off to the handler that already owned it, so nothing about
 * what these commands <em>do</em> has changed. The old flat names still work too -- they are
 * registered as hidden entries -- so nothing in a command block or a script breaks.
 */
public class GateCommand implements SubCommand
{
    private static final String REGENERATE = "regenerate";
    /** What regenerate is offered as: short to type. The long name still works. */
    private static final String REGEN = "regen";
    private static final String VALIDATE = "validate";
    private static final String BUILD = "build";
    private static final String PREVIEW = "preview";
    private static final String COMPLETE = "complete";
    private static final String FORCE = "force";
    private static final String REMOVE = "remove";
    private static final String IMPORT = "import";
    private static final String SHAPES = "shapes";
    private static final String GO = "go";
    private static final String DIAL = "dial";
    /** The job of the shape and import verbs, named apart from the verbs. */
    private static final String SHAPES_AND_IMPORTS = "shapes-and-imports";

    /** The verbs, in the order they are offered: building, using, looking after, then shapes and imports. */
    private static final List<String> VERBS = Arrays.asList(
        BUILD, PREVIEW, COMPLETE,
        "list", GO, DIAL, FORCE,
        "edit", REMOVE, REGEN, VALIDATE,
        SHAPES, IMPORT);

    /**
     * The verbs, for tab completion and help.
     *
     * @return the verb names
     */
    public static List<String> verbs()
    {
        return new ArrayList<>(VERBS);
    }

    // Bukkit reads the boolean as "handled"; every path here has handled it.
    @SuppressWarnings("java:S3516")
    @Override
    public boolean execute(final CommandSender sender, final String[] args)
    {
        if (args.length < 2)
        {
            sendVerbList(sender);
            return true;
        }
        final String verb = args[1].toLowerCase(Locale.ROOT);
        // A verb's handler answers false for a line it could not use; say that verb's usage here
        // rather than letting the dispatcher say gate's, or Bukkit plugin.yml's (#325).
        if (!dispatch(sender, args, verb) && USAGES.containsKey(verb))
        {
            sender.sendMessage(ChatText.info(ChatText.usage(sender, USAGES.get(verb))));
        }
        return true;
    }

    /** Each verb's usage, aliases included, as the guide's command table gives them. */
    private static final Map<String, String> USAGES = new HashMap<>();

    static
    {
        usage("/wormhole gate build <shape> [group]", BUILD);
        usage(GateConsoleCommands.DIAL_USAGE, DIAL);
        usage("/wormhole gate preview <action>", PREVIEW);
        usage("/wormhole gate complete <name> [idc=IDC] [net=NET]", COMPLETE, "create");
        usage("/wormhole gate list [network]", "list");
        usage("/wormhole gate go <gate|destination>", GO);
        usage("/wormhole gate force <gate|-all>", FORCE);
        usage("/wormhole gate edit <gate> <field> [value]", "edit");
        usage("/wormhole gate remove <gate> [-destroy]", REMOVE, "delete");
        usage("/wormhole gate regen <gate|-all> [-shape <shape>] [-fill] [-water]", REGEN, REGENERATE);
        usage("/wormhole gate validate <gate|-all>", VALIDATE);
        usage("/wormhole gate shapes <reload|validate|enable|disable> [name]", SHAPES);
    }

    private static void usage(final String line, final String... verbs)
    {
        for (final String verb : verbs)
        {
            USAGES.put(verb, line);
        }
    }

    /**
     * The usage line for a verb, for tests and help.
     *
     * @param verb
     *            the verb, lower case
     * @return its usage, or null for a verb with none
     */
    public static String usageOf(final String verb)
    {
        return USAGES.get(verb);
    }

    /** The verbs under the job they are for, as the guide groups them. */
    private static final String[][] JOBS = {
        { "building", BUILD, PREVIEW, COMPLETE },
        { "using", "list", GO, DIAL, FORCE },
        { "looking-after", "edit", REMOVE, REGEN, VALIDATE },
        { SHAPES_AND_IMPORTS, SHAPES, IMPORT } };

    /** @return the heading a job is listed under, in the reader's language */
    private static String jobHeading(final CommandSender sender, final String job)
    {
        if ("building".equals(job))
        {
            return Messages.get(sender, "help.gate.job.building");
        }
        if ("using".equals(job))
        {
            return Messages.get(sender, "help.gate.job.using");
        }
        if ("looking-after".equals(job))
        {
            return Messages.get(sender, "help.gate.job.looking-after");
        }
        return Messages.get(sender, "help.gate.job.shapes");
    }

    /** {@code /wormhole gate} alone: the verbs, grouped by job. */
    private static void sendVerbList(final CommandSender sender)
    {
        sender.sendMessage(ChatText.info(ChatText.usage(sender, "/wormhole gate <verb> ...")));
        final String separator = Messages.get(sender, "gate.cmd.separator");
        for (final String[] job : JOBS)
        {
            final List<String> verbs = Arrays.stream(job).skip(1).map(ChatText::command).toList();
            sender.sendMessage(ChatText.info("  " + ChatText.heading(jobHeading(sender, job[0])) + " "
                + String.join(separator, verbs)));
        }
    }

    /**
     * With coordinates a gate is built where it is told, by anyone with wormhole.config; the
     * shape-and-group form is a player's, building in front of them.
     */
    private static boolean build(final CommandSender sender, final String verb, final String[] rest)
    {
        // With a ring loaded, four words ending in a DHD option are the player form with a group and an option, not
        // a try at coordinates. With none loaded they are what they always were.
        if ((rest.length < GateConsoleCommands.SHORTEST_COORDINATE_ATTEMPT)
            || ((rest.length == GateConsoleCommands.SHORTEST_COORDINATE_ATTEMPT) && !V3ShapeRegistry.getRings().isEmpty()
                && BuildChoice.isOption(rest[3])))
        {
            return new Build().onCommand(sender, null, verb, rest);
        }
        GateConsoleCommands.build(sender, rest);
        return true;
    }

    /** Runs one verb; false when its handler could not use the line. */
    private static boolean dispatch(final CommandSender sender, final String[] args, final String verb)
    {
        // What the verb's own handler expects. The older ones were written as standalone
        // commands and read their arguments from index zero; the newer ones take the whole
        // array with the subcommand still in front. Both shapes are fed what they expect
        // rather than being rewritten.
        final String[] rest = Arrays.copyOfRange(args, 2, args.length);

        if ("edit".equals(verb))
        {
            return new GateEditCommand().execute(sender, args);
        }
        if (CommandHandlerUtils.verbIs(verb, REGEN, REGENERATE))
        {
            final String[] forHandler = new String[rest.length + 1];
            forHandler[0] = REGENERATE;
            System.arraycopy(rest, 0, forHandler, 1, rest.length);
            return new RegenerateCommand().execute(sender, forHandler);
        }
        if (IMPORT.equals(verb))
        {
            importLegacy(sender);
            return true;
        }
        if (SHAPES.equals(verb))
        {
            return new GateShapesCommand().execute(sender, args);
        }
        if (VALIDATE.equals(verb))
        {
            final String[] forHandler = new String[rest.length + 1];
            forHandler[0] = VALIDATE;
            System.arraycopy(rest, 0, forHandler, 1, rest.length);
            return new ValidateCommand().execute(sender, forHandler);
        }
        if (BUILD.equals(verb))
        {
            return build(sender, verb, rest);
        }
        if (DIAL.equals(verb))
        {
            GateConsoleCommands.dial(sender, rest);
            return true;
        }
        if (PREVIEW.equals(verb))
        {
            return Build.previewAction(sender, rest);
        }
        // create is what somebody tries first, because it is what the rest of the ecosystem
        // uses for "register the thing I just built" -- /mv create, /npc create. complete is
        // this plugin's own word from 2011 and stays the documented one, since it is the
        // second half of build-then-complete rather than a creation on its own.
        if (CommandHandlerUtils.verbIs(verb, COMPLETE, "create"))
        {
            return new Complete().onCommand(sender, null, verb, rest);
        }
        if ("list".equals(verb))
        {
            return new WXList().onCommand(sender, null, verb, rest);
        }
        if (CommandHandlerUtils.verbIs(verb, REMOVE, "delete"))
        {
            return new WXRemove().onCommand(sender, null, verb, rest);
        }
        if ("refresh".equals(verb))
        {
            return new Refresh().onCommand(sender, null, verb, rest);
        }
        if (GO.equals(verb))
        {
            return new Go().onCommand(sender, null, verb, rest);
        }
        if (FORCE.equals(verb))
        {
            return new Force().onCommand(sender, null, verb, rest);
        }

        sender.sendMessage(ChatText.error(Messages.get(sender, "gate.cmd.unknown", ChatText.command(args[1]),
            String.join(Messages.get(sender, "gate.cmd.separator"), VERBS.stream().map(ChatText::command).toList()))));
        return true;
    }

    /**
     * Brings gates in from an older Wormhole X-Treme's database.
     *
     * <p>Reports what came across and what did not, per gate. A gate can be skipped for
     * reasons that are nobody's fault -- a world that is not loaded, a name already taken --
     * and saying which is more use than a count on its own.
     *
     * @param sender
     *            who asked
     */
    private static void importLegacy(final CommandSender sender)
    {
        // Written fresh this session and given the same gap the rest of gate management
        // had: no permission check at all. Fixed at the same time as the others, on the
        // same node.
        if (CommandHandlerUtils.lacksConfigPermission(sender))
        {
            return;
        }
        final LegacyDatabaseImporter.Result result =
            LegacyDatabaseImporter.importGates();
        if (result.getProblem() != null)
        {
            sender.sendMessage(ChatText.error(result.getProblem()));
            return;
        }
        final String imported = ChatText.value(String.valueOf(result.getImported()));
        final String done;
        if (result.getImported() == 1)
        {
            done = Messages.get(sender, "gate.cmd.import.done.one", imported);
        }
        else
        {
            done = Messages.get(sender, "gate.cmd.import.done.other", imported);
        }
        sender.sendMessage(ChatText.info(done));
        if (result.getMovedExits() > 0)
        {
            final String moved = ChatText.value(String.valueOf(result.getMovedExits()));
            final String line;
            if (result.getMovedExits() == 1)
            {
                line = Messages.get(sender, "gate.cmd.import.moved-exits.one", moved);
            }
            else
            {
                line = Messages.get(sender, "gate.cmd.import.moved-exits.other", moved);
            }
            sender.sendMessage(ChatText.info(line));
        }
        final String skippedWord = ChatText.bad(Messages.get(sender, "gate.cmd.import.skipped-word"));
        for (final String skipped : result.getSkipped())
        {
            sender.sendMessage(ChatText.info(Messages.get(sender, "gate.cmd.import.skipped", skippedWord, skipped)));
        }
    }
}
