package com.gtnewhorizons.marionettenh.command.table;

import static com.gtnewhorizons.marionettenh.command.ArgSpec.bool;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.choice;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.integer;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.number;
import static com.gtnewhorizons.marionettenh.command.ArgSpec.string;

import java.util.Arrays;
import java.util.List;

import com.gtnewhorizons.marionettenh.command.ArgSpec;
import com.gtnewhorizons.marionettenh.command.CommandSpec;
import com.gtnewhorizons.marionettenh.command.CommandTable;

/** BetterQuesting's quest book. */
public final class QuestSpecs {

    private static final ArgSpec QUEST_ARG = string(
        "quest",
        "Quest id as Copy Quest ID gives it (the == is optional), an old number id, or the exact name.").required();
    private static final ArgSpec QUEST_SAVE = bool("save", "Run quest-save afterwards.").def(Boolean.FALSE);

    private static final ArgSpec QUEST_TIMEOUT = number("timeout", "Give up after this many seconds.").def(120L);

    /** The changes quest-edit and quest-create both take. */
    private static CommandSpec.Builder questEdit(CommandSpec.Builder b) {
        return b.arg(string("desc", "New description. \\n in it becomes a new line."))
            .arg(string("desc-file", "Read the new description from this UTF-8 file instead.").localPath())
            .arg(string("icon", "Icon item, modid:name@meta as items prints it."))
            .arg(
                string(
                    "props",
                    "JSON object of quest properties to set, such as {\"isMain\":true,\"visibility\":\"ALWAYS\"}. A"
                        + " property keeps the type it already has."))
            .arg(string("prereq-add", "Quests to add as prerequisites, ids or exact names, comma separated."))
            .arg(choice("prereq-type", "How prereq-add's lines show.", "normal", "implicit", "hidden"))
            .arg(string("prereq-remove", "Prerequisites to take out, comma separated."))
            .arg(string("task-add", "Add a task of this type, such as bq_standard:retrieval."))
            .arg(
                string(
                    "task-items",
                    "The added task's items, comma separated: modid:name@meta*count, ore:name*count, and {nbt} after the"
                        + " meta for a tag. @* is any meta."))
            .arg(string("task-remove", "Task indexes to take out, comma separated, as quest lists them."))
            .arg(string("reward-add", "Add a reward of this type, such as bq_standard:item or bq_standard:choice."))
            .arg(string("reward-items", "The added reward's items, written like task-items."))
            .arg(string("reward-remove", "Reward indexes to take out, comma separated."))
            .arg(
                string(
                    "patch",
                    "JSON merged into the quest's file form, keys with or without their :type suffix. null takes a key"
                        + " out and a list is patched by index, such as {\"tasks\":{\"0\":{\"consume\":1}}}."));
    }

    private QuestSpecs() {}

    public static final List<CommandSpec> ALL = Arrays.asList(
        CommandSpec.of(
            "quests",
            CommandTable.QUESTS,
            "List the BetterQuesting quest lines, or find quests by name, text or quest line in the live quest database.")
            .arg(string("search", "Regex on the quest name, formatting codes stripped, case insensitive."))
            .arg(string("text", "Regex on the name or the description, case insensitive."))
            .arg(string("line", "Only quests in this quest line, by id or a regex on its name."))
            .arg(
                integer("limit", "Most quests to return.").def(100L)
                    .range(1, 100000))
            .arg(
                integer("offset", "Skip this many matches first, for paging.").def(0L)
                    .range(0, Integer.MAX_VALUE))
            .returns(
                "Without search, text or line: lines (id, name, quests) and the quest total. Otherwise matched and"
                    + " quests with id, name, lines, main and how many tasks, rewards and prerequisites it has, plus x,"
                    + " y and size when line is given.")
            .onDedicated()
            .example("marionette quests --search \"Baked Potatoes\"")
            .build(),
        CommandSpec
            .of(
                "quest",
                CommandTable.QUESTS,
                "Show one quest the way the quest book holds it: name, description, icon, properties, prerequisites,"
                    + " tasks, rewards and where it sits in each quest line.")
            .arg(QUEST_ARG)
            .arg(
                bool("json", "Also return the quest as its DefaultQuests file has it, typed keys and all.")
                    .def(Boolean.FALSE))
            .arg(
                string(
                    "out",
                    "Write the quest in its DefaultQuests file form to this path, to edit and give back with quest-edit --from.")
                        .localPath())
            .returns(
                "id, name, desc, icon, props, prerequisites (id, name, type), tasks and rewards (index, type, items and"
                    + " their other settings), lines (id, name, x, y, size) and file, where quest-save writes it.")
            .onDedicated()
            .example("marionette quest --quest AAAAAAAAAAAAAAAAAAABug==")
            .build(),
        questEdit(
            CommandSpec.of(
                "quest-edit",
                CommandTable.QUESTS,
                "Change a quest through the same server path the in-game editor uses, so quest-save writes it exactly"
                    + " as /bq_admin default save would after an edit in the GUI.")
                .arg(QUEST_ARG)
                .arg(string("name", "New name, with section sign formatting codes if it has colours.")))
                    .arg(
                        string(
                            "from",
                            "Replace the whole quest with this file, in the DefaultQuests form quest --out writes.")
                                .localPath())
                    .arg(bool("dry-run", "Say what would change and change nothing.").def(Boolean.FALSE))
                    .arg(QUEST_SAVE)
                    .arg(QUEST_TIMEOUT)
                    .returns(
                        "id, name, changes (path, before, after, in the file form) and file. With save, the quest-save reply as saved.")
                    .onDedicated()
                    .example("marionette quest-edit --quest \"Baked Potatoes\" --props {\"isMain\":true} --save")
                    .build(),
        questEdit(
            CommandSpec
                .of(
                    "quest-create",
                    CommandTable.QUESTS,
                    "Make a new quest like the designer's New Quest tool: a blank quest (or a copy of one) placed in a"
                        + " quest line, then any of quest-edit's changes on top.")
                .arg(string("name", "Name of the new quest.").required()))
                    .arg(string("line", "Quest line to place it in, by id or a regex on its name."))
                    .arg(integer("x", "Its x in the line.").def(0L))
                    .arg(integer("y", "Its y in the line.").def(0L))
                    .arg(
                        integer("size", "Its icon size in the line.").def(24L)
                            .range(1, 1024))
                    .arg(string("copy-of", "Start from a copy of this quest instead of a blank one."))
                    .arg(QUEST_SAVE)
                    .arg(QUEST_TIMEOUT)
                    .returns(
                        "id, name, line, changes on top of the blank quest and file. With save, the quest-save reply.")
                    .onDedicated()
                    .example(
                        "marionette quest-create --name \"New Quest\" --line \"So, It Begins\" --x 48 --y 96 --task-add bq_standard:retrieval --task-items minecraft:potato")
                    .build(),
        CommandSpec
            .of(
                "quest-delete",
                CommandTable.QUESTS,
                "Delete a quest the way the editor does, which also takes it out of every quest line and every other"
                    + " quest's prerequisites.")
            .arg(QUEST_ARG)
            .arg(QUEST_SAVE)
            .arg(QUEST_TIMEOUT)
            .returns("id, name and the lines it was in. With save, the quest-save reply.")
            .onDedicated()
            .example("marionette quest-delete --quest AAAAAAAAAAAAAAAAAAABug==")
            .build(),
        CommandSpec
            .of(
                "quest-line",
                CommandTable.QUESTS,
                "Show a quest line or change it like the designer and line editor do: place, move or take out a quest,"
                    + " rename the line, move it in the list, or make a new one.")
            .arg(string("line", "Quest line id, or a regex on its name."))
            .arg(bool("create", "Make a new quest line called --name at the end of the list.").def(Boolean.FALSE))
            .arg(string("quest", "Quest to place, move or take out of the line."))
            .arg(integer("x", "Where to put the quest."))
            .arg(integer("y", "Where to put the quest."))
            .arg(
                integer("size", "The quest's icon size. Default 24 for a quest new to the line, else what it has.")
                    .range(1, 1024))
            .arg(bool("remove", "Take --quest out of this line. The quest itself stays.").def(Boolean.FALSE))
            .arg(string("name", "New name for the line."))
            .arg(string("desc", "New description for the line. \\n becomes a new line."))
            .arg(string("icon", "New icon item for the line, modid:name@meta."))
            .arg(integer("order", "Move the line to this place in the list, 0 is the top.").range(0, 100000))
            .arg(QUEST_SAVE)
            .arg(QUEST_TIMEOUT)
            .returns(
                "id, name, desc, icon, order and quests (id, name, x, y, size), plus changes when something changed. With save, the quest-save reply.")
            .onDedicated()
            .example("marionette quest-line --line \"So, It Begins\" --quest \"Baked Potatoes\" --x 120 --y 48")
            .build(),
        CommandSpec
            .of(
                "quest-save",
                CommandTable.QUESTS,
                "Write the quest database out with BetterQuesting's own /bq_admin default save and wait until every"
                    + " file is on disk. Optionally mirror the result into a modpack checkout.")
            .arg(
                string(
                    "to",
                    "Then replace this DefaultQuests folder with the result, such as a modpack checkout's"
                        + " config/betterquesting/DefaultQuests. It has to hold a quest database already, or be empty.")
                            .localPath())
            .arg(
                bool(
                    "lang",
                    "Also export template.lang like /bq_admin default exportlang. It stays in the game folder, to"
                        + " never copies it.").def(Boolean.FALSE))
            .arg(QUEST_TIMEOUT)
            .returns(
                "dir, quests, lines, files and seconds, langFile with lang, and with to: target, added, removed,"
                    + " changed and the first changed files.")
            .onDedicated()
            .example("marionette quest-save --to C:/code/GT-New-Horizons-Modpack/config/betterquesting/DefaultQuests")
            .build(),
        CommandSpec
            .of(
                "quest-load",
                CommandTable.QUESTS,
                "Load the quest database from DefaultQuests like /bq_admin default load, after copying another"
                    + " DefaultQuests folder over it when from is given. Player progress stays.")
            .arg(string("from", "DefaultQuests folder to copy in first, such as a modpack checkout's.").localPath())
            .arg(bool("edit-mode", "Also switch the quest book's edit mode on or off, like /bq_admin edit."))
            .arg(QUEST_TIMEOUT)
            .returns("dir, quests, lines and editMode.")
            .onDedicated()
            .example(
                "marionette quest-load --from C:/code/GT-New-Horizons-Modpack/config/betterquesting/DefaultQuests --edit-mode true")
            .build());
}
