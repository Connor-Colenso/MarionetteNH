package com.gtnewhorizons.marionettenh.compat.betterquesting;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Stream;

import net.minecraft.command.ICommandSender;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.oredict.OreDictionary;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.gtnewhorizons.marionettenh.common.data.Nbt;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;

import betterquesting.api.properties.NativeProps;
import betterquesting.api.questing.IQuest;
import betterquesting.api.questing.IQuestLine;
import betterquesting.api.questing.IQuestLineEntry;
import betterquesting.api.questing.rewards.IReward;
import betterquesting.api.questing.tasks.ITask;
import betterquesting.api.storage.BQ_Settings;
import betterquesting.api.utils.BigItemStack;
import betterquesting.api.utils.JsonHelper;
import betterquesting.api.utils.NBTConverter;
import betterquesting.api.utils.UuidConverter;
import betterquesting.api2.registry.IFactoryData;
import betterquesting.api2.storage.DBEntry;
import betterquesting.api2.storage.INBTSaveLoad;
import betterquesting.api2.utils.TextFormattingUtils;
import betterquesting.commands.admin.QuestCommandDefaults;
import betterquesting.handlers.SaveLoadHandler;
import betterquesting.network.handlers.NetChapterSync;
import betterquesting.network.handlers.NetQuestEdit;
import betterquesting.network.handlers.NetSettingSync;
import betterquesting.questing.QuestDatabase;
import betterquesting.questing.QuestInstance;
import betterquesting.questing.QuestLine;
import betterquesting.questing.QuestLineDatabase;
import betterquesting.questing.QuestLineEntry;
import betterquesting.questing.rewards.RewardRegistry;
import betterquesting.questing.tasks.TaskRegistry;
import betterquesting.storage.QuestSettings;

/**
 * Quest book editing that ends up byte for byte where an edit in the GUI would. Every change is made the way the
 * editor makes it: on a copy of the quest or line, which is then handed to the same server code the editor's packets
 * reach. Saving is BetterQuesting's own /bq_admin default save. Only loaded once QuestCommands has checked that
 * BetterQuesting is there, and everything here runs on the server thread.
 */
final class Quests {

    private static final int MAX_CHANGES = 300;
    private static final int MAX_LISTED = 50;
    private static final String[] ITEM_LISTS = { "requiredItems", "rewards", "choices", "items" };

    private Quests() {}

    static Object run(String command, Map<String, Object> args) throws Exception {
        switch (command) {
            case "quests":
                return list(args);
            case "quest":
                return show(args);
            case "quest-edit":
                return edit(args);
            case "quest-create":
                return create(args);
            case "quest-delete":
                return delete(args);
            case "quest-line":
                return line(args);
            case "quest-save":
                return save(args);
            case "quest-load":
                return load(args);
            default:
                throw new CommandException("bad_args", "no quest command " + command);
        }
    }

    // ---- finding things ----

    static String id(UUID uuid) {
        return UuidConverter.encodeUuid(uuid);
    }

    /** Copy Quest ID's form with or without its padding, an old number id, or a plain UUID. Null for anything else. */
    static UUID parseId(String text) {
        String t = text.trim()
            .replace('+', '-')
            .replace('/', '_');
        try {
            if (t.matches("\\d{1,9}")) return UuidConverter.convertLegacyId(Integer.parseInt(t));
            if (t.length() == 36 && t.charAt(8) == '-') return UUID.fromString(t);
            if (t.matches("[A-Za-z0-9_-]{22}(==)?")) return UuidConverter.decodeUuid(t.length() == 22 ? t + "==" : t);
        } catch (IllegalArgumentException e) {
            return null;
        }
        return null;
    }

    static String plain(String text) {
        return text == null ? "" : TextFormattingUtils.stripFormatting(text);
    }

    private static String name(IQuest quest) {
        return quest.getProperty(NativeProps.NAME);
    }

    private static String name(IQuestLine line) {
        return line.getProperty(NativeProps.NAME);
    }

    static Map.Entry<UUID, IQuest> findQuest(String text) {
        UUID id = parseId(text);
        if (id != null) {
            IQuest quest = QuestDatabase.INSTANCE.get(id);
            if (quest != null) return entry(id, quest);
        }
        String wanted = plain(text).trim();
        List<Map.Entry<UUID, IQuest>> exact = new ArrayList<>();
        List<String> close = new ArrayList<>();
        for (Map.Entry<UUID, IQuest> e : QuestDatabase.INSTANCE.entrySet()) {
            String name = plain(name(e.getValue())).trim();
            if (name.equalsIgnoreCase(wanted)) exact.add(e);
            else if (close.size() < 8 && name.toLowerCase()
                .contains(wanted.toLowerCase())) close.add(name + " (" + id(e.getKey()) + ")");
        }
        if (exact.size() == 1) return exact.get(0);
        if (exact.isEmpty()) {
            throw new CommandException(
                "not_found",
                "no quest has the id or name " + text + (close.isEmpty() ? "" : ". Names with it in: " + close));
        }
        List<String> ids = new ArrayList<>();
        for (Map.Entry<UUID, IQuest> e : exact) ids.add(id(e.getKey()));
        throw new CommandException(
            "ambiguous",
            exact.size() + " quests are called " + wanted + ", give one of their ids: " + ids);
    }

    static Map.Entry<UUID, IQuestLine> findLine(String text) {
        UUID id = parseId(text);
        if (id != null) {
            IQuestLine line = QuestLineDatabase.INSTANCE.get(id);
            if (line != null) return entry(id, line);
        }
        String wanted = plain(text).trim();
        Pattern regex;
        try {
            regex = Pattern.compile(wanted, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        } catch (PatternSyntaxException e) {
            regex = Pattern.compile(Pattern.quote(wanted), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }
        List<Map.Entry<UUID, IQuestLine>> found = new ArrayList<>();
        for (Map.Entry<UUID, IQuestLine> e : QuestLineDatabase.INSTANCE.getOrderedEntries()) {
            String name = plain(name(e.getValue())).trim();
            if (name.equalsIgnoreCase(wanted)) return e;
            if (regex.matcher(name)
                .find()) found.add(e);
        }
        if (found.size() == 1) return found.get(0);
        List<String> names = new ArrayList<>();
        for (Map.Entry<UUID, IQuestLine> e : (found.isEmpty() ? QuestLineDatabase.INSTANCE.getOrderedEntries()
            : found)) {
            names.add(plain(name(e.getValue())) + " (" + id(e.getKey()) + ")");
        }
        if (found.isEmpty())
            throw new CommandException("not_found", "no quest line matches " + text + ". Lines: " + names);
        throw new CommandException("ambiguous", text + " matches " + found.size() + " quest lines: " + names);
    }

    private static <K, V> Map.Entry<K, V> entry(K key, V value) {
        return new java.util.AbstractMap.SimpleImmutableEntry<>(key, value);
    }

    private static List<Map.Entry<UUID, IQuestLine>> linesOf(UUID quest) {
        List<Map.Entry<UUID, IQuestLine>> out = new ArrayList<>();
        for (Map.Entry<UUID, IQuestLine> e : QuestLineDatabase.INSTANCE.getOrderedEntries()) {
            if (e.getValue()
                .get(quest) != null) out.add(e);
        }
        return out;
    }

    private static Pattern regex(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value == null) return null;
        try {
            return Pattern.compile((String) value, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        } catch (PatternSyntaxException e) {
            throw new CommandException("bad_args", "bad regex for " + name + ": " + e.getDescription());
        }
    }

    // ---- quests ----

    private static Object list(Map<String, Object> args) {
        Pattern search = regex(args, "search");
        Pattern text = regex(args, "text");
        String lineArg = (String) args.get("line");
        Map<String, Object> out = new LinkedHashMap<>();
        if (search == null && text == null && lineArg == null) {
            List<Object> lines = new ArrayList<>();
            for (Map.Entry<UUID, IQuestLine> e : QuestLineDatabase.INSTANCE.getOrderedEntries()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", id(e.getKey()));
                row.put("name", plain(name(e.getValue())));
                row.put(
                    "quests",
                    (long) e.getValue()
                        .size());
                lines.add(row);
            }
            out.put("quests", (long) QuestDatabase.INSTANCE.size());
            out.put("lines", lines);
            return out;
        }
        Map.Entry<UUID, IQuestLine> line = lineArg == null ? null : findLine(lineArg);
        List<Map.Entry<UUID, IQuest>> candidates = new ArrayList<>();
        if (line != null) {
            List<Map.Entry<UUID, IQuestLineEntry>> placed = new ArrayList<>(
                line.getValue()
                    .entrySet());
            placed.sort(
                Comparator.comparingInt(
                    (Map.Entry<UUID, IQuestLineEntry> e) -> e.getValue()
                        .getPosY())
                    .thenComparingInt(
                        e -> e.getValue()
                            .getPosX()));
            for (Map.Entry<UUID, IQuestLineEntry> e : placed) {
                IQuest quest = QuestDatabase.INSTANCE.get(e.getKey());
                if (quest != null) candidates.add(entry(e.getKey(), quest));
            }
        } else {
            candidates.addAll(QuestDatabase.INSTANCE.entrySet());
            candidates.sort(Comparator.comparing(e -> plain(name(e.getValue())).toLowerCase()));
        }
        int limit = ((Long) args.get("limit")).intValue();
        long offset = (Long) args.get("offset");
        long matched = 0;
        List<Object> rows = new ArrayList<>();
        for (Map.Entry<UUID, IQuest> e : candidates) {
            IQuest quest = e.getValue();
            String name = plain(name(quest));
            if (search != null && !search.matcher(name)
                .find()) continue;
            if (text != null && !text.matcher(name)
                .find()
                && !text.matcher(plain(quest.getProperty(NativeProps.DESC)))
                    .find())
                continue;
            matched++;
            if (matched <= offset || rows.size() >= limit) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id(e.getKey()));
            row.put("name", name);
            List<Object> lineNames = new ArrayList<>();
            for (Map.Entry<UUID, IQuestLine> l : linesOf(e.getKey())) lineNames.add(plain(name(l.getValue())));
            row.put("lines", lineNames);
            row.put("main", quest.getProperty(NativeProps.MAIN));
            row.put(
                "tasks",
                (long) quest.getTasks()
                    .size());
            row.put(
                "rewards",
                (long) quest.getRewards()
                    .size());
            row.put(
                "prerequisites",
                (long) quest.getRequirements()
                    .size());
            if (line != null) {
                IQuestLineEntry placed = line.getValue()
                    .get(e.getKey());
                row.put("x", (long) placed.getPosX());
                row.put("y", (long) placed.getPosY());
                row.put("size", (long) placed.getSize());
            }
            rows.add(row);
        }
        if (line != null) {
            out.put("line", id(line.getKey()));
            out.put("lineName", plain(name(line.getValue())));
        }
        out.put("matched", matched);
        out.put("quests", rows);
        return out;
    }

    // ---- quest ----

    private static Object show(Map<String, Object> args) throws Exception {
        Map.Entry<UUID, IQuest> e = findQuest((String) args.get("quest"));
        Map<String, Object> out = describe(e.getKey(), e.getValue());
        NBTTagCompound file = fileForm(e.getKey(), e.getValue());
        JsonObject json = NBTConverter.NBTtoJSON_Compound(file, new JsonObject(), true);
        if (Boolean.TRUE.equals(args.get("json"))) out.put("json", plainJson(json));
        if (args.get("out") != null) {
            File target = new File((String) args.get("out"));
            if (target.getParentFile() != null) target.getParentFile()
                .mkdirs();
            JsonHelper.WriteToFile2(target, json)
                .get();
            out.put("out", target.getAbsolutePath());
        }
        return out;
    }

    /** What /bq_admin default save writes for a quest. */
    private static NBTTagCompound fileForm(UUID id, IQuest quest) {
        NBTTagCompound tag = quest.writeToNBT(new NBTTagCompound());
        NBTConverter.UuidValueType.QUEST.writeId(id, tag);
        return tag;
    }

    private static Map<String, Object> describe(UUID id, IQuest quest) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id(id));
        out.put("uuid", id.toString());
        String name = name(quest);
        out.put("name", name);
        if (!plain(name).equals(name)) out.put("plainName", plain(name));
        out.put("desc", quest.getProperty(NativeProps.DESC));
        out.put("icon", itemSpec(quest.getProperty(NativeProps.ICON)));
        NBTTagCompound tag = quest.writeToNBT(new NBTTagCompound());
        Object props = plainNbt(
            tag.getCompoundTag("properties")
                .getCompoundTag("betterquesting"));
        if (props instanceof Map) {
            ((Map<?, ?>) props).remove("name");
            ((Map<?, ?>) props).remove("desc");
            ((Map<?, ?>) props).remove("icon");
        }
        out.put("props", props);
        List<Object> prereqs = new ArrayList<>();
        for (UUID req : quest.getRequirements()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id(req));
            IQuest other = QuestDatabase.INSTANCE.get(req);
            row.put("name", other == null ? null : plain(name(other)));
            if (other == null) row.put("missing", Boolean.TRUE);
            row.put(
                "type",
                quest.getRequirementType(req)
                    .name()
                    .toLowerCase());
            prereqs.add(row);
        }
        out.put("prerequisites", prereqs);
        List<Object> tasks = new ArrayList<>();
        for (DBEntry<ITask> task : quest.getTasks()
            .getEntries()) {
            tasks.add(
                part(
                    task.getID(),
                    task.getValue()
                        .getFactoryID(),
                    task.getValue()
                        .writeToNBT(new NBTTagCompound()),
                    "taskID"));
        }
        out.put("tasks", tasks);
        List<Object> rewards = new ArrayList<>();
        for (DBEntry<IReward> reward : quest.getRewards()
            .getEntries()) {
            rewards.add(
                part(
                    reward.getID(),
                    reward.getValue()
                        .getFactoryID(),
                    reward.getValue()
                        .writeToNBT(new NBTTagCompound()),
                    "rewardID"));
        }
        out.put("rewards", rewards);
        List<Object> lines = new ArrayList<>();
        for (Map.Entry<UUID, IQuestLine> l : linesOf(id)) {
            IQuestLineEntry placed = l.getValue()
                .get(id);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id(l.getKey()));
            row.put("name", plain(name(l.getValue())));
            row.put("x", (long) placed.getPosX());
            row.put("y", (long) placed.getPosY());
            row.put("size", (long) placed.getSize());
            lines.add(row);
        }
        out.put("lines", lines);
        out.put("file", filePath(id, quest));
        return out;
    }

    /** A task or reward: its type, its items as item specs, and everything else it stores. */
    private static Map<String, Object> part(int index, ResourceLocation type, NBTTagCompound tag, String typeKey) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("index", (long) index);
        row.put("type", String.valueOf(type));
        for (String list : ITEM_LISTS) {
            if (!tag.hasKey(list, 9)) continue;
            List<Object> items = new ArrayList<>();
            NBTTagList entries = tag.getTagList(list, 10);
            for (int i = 0; i < entries.tagCount(); i++) {
                items.add(itemSpec(BigItemStack.loadItemStackFromNBT(entries.getCompoundTagAt(i))));
            }
            row.put(list, items);
            tag.removeTag(list);
        }
        tag.removeTag("index");
        tag.removeTag(typeKey);
        Object rest = plainNbt(tag);
        if (rest instanceof Map && !((Map<?, ?>) rest).isEmpty()) row.put("settings", rest);
        return row;
    }

    /** Where /bq_admin default save puts this quest's file, from the game folder. */
    private static String filePath(UUID id, IQuest quest) {
        List<Map.Entry<UUID, IQuestLine>> lines = linesOf(id);
        String dir = lines.isEmpty() ? QuestCommandDefaults.NO_QUEST_LINE_DIRECTORY
            : lines.size() == 1 ? fileName(
                name(
                    lines.get(0)
                        .getValue()),
                lines.get(0)
                    .getKey())
                : QuestCommandDefaults.MULTI_QUEST_LINE_DIRECTORY;
        return BQ_Settings.defaultDir + QuestCommandDefaults.DEFAULT_FILE
            + "/"
            + QuestCommandDefaults.QUEST_DIR
            + "/"
            + dir
            + "/"
            + fileName(name(quest), id)
            + ".json";
    }

    /** QuestCommandDefaults.save's own naming. */
    private static String fileName(String name, UUID id) {
        String cut = plain(name).replaceAll("[^a-zA-Z0-9]", "");
        if (cut.length() > QuestCommandDefaults.FILE_NAME_MAX_LENGTH) {
            cut = cut.substring(0, QuestCommandDefaults.FILE_NAME_MAX_LENGTH);
        }
        return cut + "-" + UuidConverter.encodeUuid(id);
    }

    // ---- quest-edit and quest-create ----

    private static Object edit(Map<String, Object> args) throws Exception {
        Map.Entry<UUID, IQuest> e = findQuest((String) args.get("quest"));
        UUID id = e.getKey();
        NBTTagCompound before = e.getValue()
            .writeToNBT(new NBTTagCompound());
        NBTTagCompound after = applyEdits(id, before, args);
        List<Object> changes = diff(before, after);
        boolean dryRun = Boolean.TRUE.equals(args.get("dry-run"));
        if (!dryRun && !changes.isEmpty()) commit(id, after);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id(id));
        IQuest now = QuestDatabase.INSTANCE.get(id);
        out.put("name", name(now));
        out.put("dryRun", dryRun);
        out.put("changed", !changes.isEmpty());
        out.put("changes", clip(changes));
        out.put("file", filePath(id, now));
        return dryRun ? out : withSave(out, args);
    }

    private static Object create(Map<String, Object> args) throws Exception {
        Map.Entry<UUID, IQuestLine> line = args.get("line") == null ? null : findLine((String) args.get("line"));
        Map.Entry<UUID, IQuest> template = args.get("copy-of") == null ? null : findQuest((String) args.get("copy-of"));
        UUID id = QuestDatabase.INSTANCE.generateKey();
        // The designer's New Quest tool: a quest under a fresh id, then the line it was dropped on.
        NBTTagCompound entry = NBTConverter.UuidValueType.QUEST.writeId(id);
        if (template != null) {
            entry.setTag(
                "config",
                template.getValue()
                    .writeToNBT(new NBTTagCompound()));
        }
        // A bad item, type or prerequisite has to fail before there's a quest, or it leaves a blank one behind
        applyEdits(
            id,
            template == null ? new QuestInstance().writeToNBT(new NBTTagCompound()) : entry.getCompoundTag("config"),
            args);
        NBTTagList created = new NBTTagList();
        created.appendTag(entry);
        NetQuestEdit.createQuests(created);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id(id));
        if (line != null) {
            int size = ((Long) args.get("size")).intValue();
            QuestLine work = copy(line.getValue());
            work.put(
                id,
                new QuestLineEntry(((Long) args.get("x")).intValue(), ((Long) args.get("y")).intValue(), size, size));
            commitLine(line.getKey(), line.getValue(), work);
            out.put("line", plain(name(line.getValue())));
        }
        // Then the quest editor fills it in.
        IQuest quest = QuestDatabase.INSTANCE.get(id);
        NBTTagCompound before = quest.writeToNBT(new NBTTagCompound());
        NBTTagCompound after = applyEdits(id, before, args);
        List<Object> changes = diff(before, after);
        if (!changes.isEmpty()) commit(id, after);
        quest = QuestDatabase.INSTANCE.get(id);
        out.put("name", name(quest));
        out.put("changes", clip(changes));
        out.put("file", filePath(id, quest));
        return withSave(out, args);
    }

    /** NetQuestEdit's edit action, the one the editor's every change ends in. */
    private static void commit(UUID id, NBTTagCompound config) {
        NBTTagCompound entry = NBTConverter.UuidValueType.QUEST.writeId(id);
        entry.setTag("config", config);
        NBTTagList list = new NBTTagList();
        list.appendTag(entry);
        NetQuestEdit.editQuests(list);
    }

    /**
     * Works on a copy the way the GUI works on the client's copy of a quest. API calls first, in the order the editor
     * screens would make them, then the raw NBT changes, then one more pass through a quest so the result is what
     * BetterQuesting itself would hold.
     */
    private static NBTTagCompound applyEdits(UUID id, NBTTagCompound base, Map<String, Object> args) throws Exception {
        QuestInstance work = new QuestInstance();
        if (args.get("from") != null) {
            NBTTagCompound file = readQuestFile(new File((String) args.get("from")));
            Optional<UUID> fileId = NBTConverter.UuidValueType.QUEST.tryReadId(file);
            if (fileId.isPresent() && !fileId.get()
                .equals(id)) {
                throw new CommandException(
                    "wrong_quest",
                    "that file is quest " + id(fileId.get())
                        + ", not "
                        + id(id)
                        + ". Use quest-create --copy-of for a copy");
            }
            file.removeTag("questIDHigh");
            file.removeTag("questIDLow");
            work.readFromNBT(file);
        } else {
            work.readFromNBT(base);
        }
        if (args.get("name") != null) work.setProperty(NativeProps.NAME, (String) args.get("name"));
        String desc = description(args);
        if (desc != null) work.setProperty(NativeProps.DESC, desc);
        if (args.get("icon") != null) work.setProperty(NativeProps.ICON, stack((String) args.get("icon")));

        for (String text : split((String) args.get("prereq-remove"))) {
            UUID req = parseId(text);
            if (req == null || !work.getRequirements()
                .contains(req)) req = findQuest(text).getKey();
            if (!work.getRequirements()
                .contains(req)) throw new CommandException("not_found", text + " isn't a prerequisite of this quest");
            Set<UUID> left = new LinkedHashSet<>(work.getRequirements());
            left.remove(req);
            work.setRequirements(left);
        }
        String type = (String) args.get("prereq-type");
        for (String text : split((String) args.get("prereq-add"))) {
            UUID req = findQuest(text).getKey();
            if (req.equals(id)) throw new CommandException("bad_args", "a quest can't be its own prerequisite");
            work.getRequirements()
                .add(req);
            if (type != null) work.setRequirementType(req, IQuest.RequirementType.valueOf(type.toUpperCase()));
        }

        for (String index : split((String) args.get("task-remove"))) {
            if (!work.getTasks()
                .removeID(index(index))) throw new CommandException("not_found", "this quest has no task " + index);
        }
        for (String index : split((String) args.get("reward-remove"))) {
            if (!work.getRewards()
                .removeID(index(index))) throw new CommandException("not_found", "this quest has no reward " + index);
        }
        if (args.get("task-add") != null) {
            ITask task = newTask((String) args.get("task-add"));
            if (args.get("task-items") != null) setItems(task, (String) args.get("task-items"), "that task");
            work.getTasks()
                .add(
                    work.getTasks()
                        .nextID(),
                    task);
        } else if (args.get("task-items") != null) {
            throw new CommandException("bad_args", "task-items goes with task-add");
        }
        if (args.get("reward-add") != null) {
            IReward reward = newReward((String) args.get("reward-add"));
            if (args.get("reward-items") != null) setItems(reward, (String) args.get("reward-items"), "that reward");
            work.getRewards()
                .add(
                    work.getRewards()
                        .nextID(),
                    reward);
        } else if (args.get("reward-items") != null) {
            throw new CommandException("bad_args", "reward-items goes with reward-add");
        }

        NBTTagCompound tag = work.writeToNBT(new NBTTagCompound());
        boolean raw = false;
        if (args.get("props") != null) {
            JsonObject props = parseObject((String) args.get("props"), "props");
            JsonObject inner = new JsonObject();
            inner.add("betterquesting", props);
            JsonObject patch = new JsonObject();
            patch.add("properties", inner);
            merge(tag, patch);
            raw = true;
        }
        if (args.get("patch") != null) {
            merge(tag, parseObject((String) args.get("patch"), "patch"));
            raw = true;
        }
        if (!raw) return tag;
        QuestInstance check = new QuestInstance();
        check.readFromNBT(tag);
        return check.writeToNBT(new NBTTagCompound());
    }

    private static String description(Map<String, Object> args) throws IOException {
        if (args.get("desc-file") != null) {
            if (args.get("desc") != null) throw new CommandException("bad_args", "give desc or desc-file, not both");
            return new String(
                Files.readAllBytes(new File((String) args.get("desc-file")).toPath()),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        Object desc = args.get("desc");
        return desc == null ? null : ((String) desc).replace("\\n", "\n");
    }

    private static NBTTagCompound readQuestFile(File file) throws IOException {
        if (!file.isFile()) throw new CommandException("not_found", "no file " + file);
        JsonElement json;
        try (Reader in = new InputStreamReader(Files.newInputStream(file.toPath()), StandardCharsets.UTF_8)) {
            json = new JsonParser().parse(in);
        } catch (RuntimeException e) {
            throw new CommandException("bad_args", file + " isn't valid JSON: " + e.getMessage());
        }
        if (!json.isJsonObject()) throw new CommandException("bad_args", file + " doesn't hold a JSON object");
        return NBTConverter.JSONtoNBT_Object(json.getAsJsonObject(), new NBTTagCompound(), true);
    }

    private static JsonObject parseObject(String text, String what) {
        try {
            JsonElement json = new JsonParser().parse(text);
            if (json.isJsonObject()) return json.getAsJsonObject();
        } catch (RuntimeException e) {
            throw new CommandException("bad_args", what + " isn't valid JSON: " + e.getMessage());
        }
        throw new CommandException("bad_args", what + " has to be a JSON object");
    }

    private static int index(String text) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            throw new CommandException("bad_args", "not an index: " + text);
        }
    }

    private static ITask newTask(String type) {
        IFactoryData<ITask, NBTTagCompound> factory = TaskRegistry.INSTANCE.getFactory(new ResourceLocation(type));
        if (factory == null) {
            Set<String> known = new TreeSet<>();
            for (IFactoryData<ITask, NBTTagCompound> f : TaskRegistry.INSTANCE.getAll()) {
                known.add(String.valueOf(f.getRegistryName()));
            }
            throw new CommandException("not_found", "no task type " + type + ". Types: " + known);
        }
        return factory.createNew();
    }

    private static IReward newReward(String type) {
        IFactoryData<IReward, NBTTagCompound> factory = RewardRegistry.INSTANCE.getFactory(new ResourceLocation(type));
        if (factory == null) {
            Set<String> known = new TreeSet<>();
            for (IFactoryData<IReward, NBTTagCompound> f : RewardRegistry.INSTANCE.getAll()) {
                known.add(String.valueOf(f.getRegistryName()));
            }
            throw new CommandException("not_found", "no reward type " + type + ". Types: " + known);
        }
        return factory.createNew();
    }

    /** Fills a task's or reward's item list the way its item picker would, one BigItemStack per entry. */
    @SuppressWarnings("unchecked")
    private static void setItems(INBTSaveLoad<NBTTagCompound> part, String specs, String what) {
        NBTTagCompound tag = part.writeToNBT(new NBTTagCompound());
        String key = null;
        for (String list : ITEM_LISTS) {
            if (tag.hasKey(list, 9)) {
                key = list;
                break;
            }
        }
        if (key == null) {
            throw new CommandException(
                "bad_args",
                what + " has no item list, its keys are "
                    + new TreeSet<>((Set<String>) tag.func_150296_c())
                    + ". Set them with --patch instead");
        }
        NBTTagList items = new NBTTagList();
        for (String spec : split(specs)) items.appendTag(stack(spec).writeToNBT(new NBTTagCompound()));
        tag.setTag(key, items);
        part.readFromNBT(tag);
    }

    // ---- items ----

    /** modid:name@meta{nbt}*count, @* for any meta, or ore:name*count. */
    static BigItemStack stack(String spec) {
        String s = spec.trim();
        int count = 1;
        int star = s.lastIndexOf('*');
        if (star > 0 && star > s.lastIndexOf('}')
            && s.substring(star + 1)
                .matches("\\d+")) {
            count = Integer.parseInt(s.substring(star + 1));
            s = s.substring(0, star);
        }
        NBTTagCompound tag = null;
        int brace = s.indexOf('{');
        if (brace > 0) {
            try {
                NBTBase parsed = Nbt.parse(s.substring(brace));
                if (!(parsed instanceof NBTTagCompound))
                    throw new CommandException("bad_args", "nbt has to be a {compound}");
                tag = (NBTTagCompound) parsed;
            } catch (NBTException e) {
                throw new CommandException("bad_args", "bad nbt in " + spec + ": " + e.getMessage());
            }
            s = s.substring(0, brace);
        }
        BigItemStack big;
        if (s.startsWith("ore:")) {
            String ore = s.substring(4);
            List<ItemStack> ores = OreDictionary.getOres(ore);
            if (ores.isEmpty()) throw new CommandException("not_found", "nothing is in the ore dictionary as " + ore);
            big = new BigItemStack(
                ores.get(0)
                    .copy());
            big.setOreDict(ore);
        } else {
            int meta = 0;
            int at = s.lastIndexOf('@');
            if (at > 0) {
                String m = s.substring(at + 1);
                try {
                    meta = "*".equals(m) ? OreDictionary.WILDCARD_VALUE : Integer.parseInt(m);
                } catch (NumberFormatException e) {
                    throw new CommandException("bad_args", "bad meta in " + spec);
                }
                s = s.substring(0, at);
            }
            Item item = (Item) Item.itemRegistry.getObject(s);
            if (item == null) throw new CommandException("not_found", "no item called " + s);
            big = new BigItemStack(new ItemStack(item, 1, meta));
        }
        big.stackSize = count;
        if (tag != null) big.SetTagCompound(tag);
        return big;
    }

    static String itemSpec(BigItemStack big) {
        if (big == null) return null;
        ItemStack base = big.getBaseStack();
        String id = base.getItem() == null ? "?" : String.valueOf(Item.itemRegistry.getNameForObject(base.getItem()));
        int meta = base.getItemDamage();
        StringBuilder out = new StringBuilder(id);
        out.append('@')
            .append(meta == OreDictionary.WILDCARD_VALUE ? "*" : String.valueOf(meta));
        if (big.HasTagCompound()) out.append(big.GetTagCompound());
        out.append('*')
            .append(big.stackSize);
        if (big.hasOreDict()) out.append(" ore:")
            .append(big.getOreDict());
        return out.toString();
    }

    /** Splits on commas outside braces, brackets and quotes, so an item's NBT can have commas. */
    static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        int depth = 0;
        boolean quoted = false;
        StringBuilder current = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c == '"') quoted = !quoted;
            else if (!quoted && (c == '{' || c == '[')) depth++;
            else if (!quoted && (c == '}' || c == ']')) depth--;
            if (c == ',' && depth == 0 && !quoted) {
                if (current.toString()
                    .trim()
                    .length() > 0)
                    out.add(
                        current.toString()
                            .trim());
                current.setLength(0);
                continue;
            }
            current.append(c);
        }
        if (current.toString()
            .trim()
            .length() > 0)
            out.add(
                current.toString()
                    .trim());
        return out;
    }

    // ---- raw NBT patches ----

    /**
     * Merges a JSON patch into a tag in the DefaultQuests file form. A key may carry its :type suffix or not. Without
     * one an existing key keeps its type and a new one gets what BetterQuesting would guess. null removes a key, and a
     * list takes an object of index keys, where the index one past the end appends.
     */
    static void merge(NBTTagCompound target, JsonObject patch) {
        for (Map.Entry<String, JsonElement> e : patch.entrySet()) {
            String key = e.getKey();
            byte type = -1;
            int colon = key.lastIndexOf(':');
            if (colon > 0) {
                try {
                    type = Byte.parseByte(key.substring(colon + 1));
                    key = key.substring(0, colon);
                } catch (NumberFormatException ignored) {
                    // a colon that is part of the name
                }
            }
            JsonElement value = e.getValue();
            NBTBase existing = target.getTag(key);
            if (value.isJsonNull()) {
                target.removeTag(key);
            } else if (value.isJsonObject() && existing instanceof NBTTagCompound && (type < 0 || type == 10)) {
                merge((NBTTagCompound) existing, value.getAsJsonObject());
            } else if (value.isJsonObject() && existing instanceof NBTTagList && (type < 0 || type == 9)) {
                mergeList((NBTTagList) existing, value.getAsJsonObject());
            } else {
                target.setTag(key, convert(value, type >= 0 ? type : existing == null ? -1 : existing.getId()));
            }
        }
    }

    private static void mergeList(NBTTagList list, JsonObject patch) {
        List<NBTBase> items = new ArrayList<>(NBTConverter.getTagList(list));
        Set<Integer> removed = new TreeSet<>(Collections.reverseOrder());
        for (Map.Entry<String, JsonElement> e : patch.entrySet()) {
            String key = e.getKey();
            byte type = -1;
            int colon = key.indexOf(':');
            int index;
            try {
                if (colon > 0) type = Byte.parseByte(key.substring(colon + 1));
                index = Integer.parseInt(colon > 0 ? key.substring(0, colon) : key);
            } catch (NumberFormatException ex) {
                throw new CommandException("bad_args", "a list is patched by index, not " + key);
            }
            JsonElement value = e.getValue();
            if (index < 0 || index > items.size()) {
                throw new CommandException(
                    "bad_args",
                    "index " + index + " is past the end of a list of " + items.size());
            }
            if (value.isJsonNull()) {
                if (index < items.size()) removed.add(index);
                continue;
            }
            NBTBase current = index < items.size() ? items.get(index) : null;
            if (value.isJsonObject() && current instanceof NBTTagCompound && (type < 0 || type == 10)) {
                merge((NBTTagCompound) current, value.getAsJsonObject());
                continue;
            }
            NBTBase made = convert(value, type >= 0 ? type : current == null ? -1 : current.getId());
            if (index == items.size()) items.add(made);
            else items.set(index, made);
        }
        for (int index : removed) items.remove(index);
        while (list.tagCount() > 0) list.removeTag(0);
        for (NBTBase item : items) list.appendTag(item);
    }

    /** BetterQuesting's own JSON reading, so a value comes out exactly as loading it from a file would. */
    private static NBTBase convert(JsonElement value, byte type) {
        JsonObject wrapper = new JsonObject();
        wrapper.add(type > 0 ? "v:" + type : "v", value);
        return NBTConverter.JSONtoNBT_Object(wrapper, new NBTTagCompound(), true)
            .getTag("v");
    }

    // ---- what changed ----

    static List<Object> diff(NBTTagCompound before, NBTTagCompound after) {
        List<Object> out = new ArrayList<>();
        diff(
            "",
            NBTConverter.NBTtoJSON_Compound(before, new JsonObject(), true),
            NBTConverter.NBTtoJSON_Compound(after, new JsonObject(), true),
            out);
        return out;
    }

    private static void diff(String path, JsonElement a, JsonElement b, List<Object> out) {
        // A quest keeps its prerequisites in a hash set, so their order in the list means nothing.
        if (path.equals("preRequisites")) {
            a = prerequisites(a);
            b = prerequisites(b);
        }
        if (a != null && a.equals(b)) return;
        if (a != null && b != null && a.isJsonObject() && b.isJsonObject()) {
            Map<String, JsonElement> left = untyped(a.getAsJsonObject());
            Map<String, JsonElement> right = untyped(b.getAsJsonObject());
            Set<String> keys = new LinkedHashSet<>(left.keySet());
            keys.addAll(right.keySet());
            for (String key : keys) diff(path.isEmpty() ? key : path + "." + key, left.get(key), right.get(key), out);
            return;
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("path", path);
        row.put("before", plainJson(untypedDeep(a)));
        row.put("after", plainJson(untypedDeep(b)));
        out.add(row);
    }

    /** The prerequisite list as quest id and name to how its line shows. */
    private static JsonElement prerequisites(JsonElement list) {
        if (list == null || !list.isJsonObject()) return list;
        JsonObject out = new JsonObject();
        for (Map.Entry<String, JsonElement> e : list.getAsJsonObject()
            .entrySet()) {
            if (!e.getValue()
                .isJsonObject()) continue;
            NBTTagCompound tag = NBTConverter.JSONtoNBT_Object(
                e.getValue()
                    .getAsJsonObject(),
                new NBTTagCompound(),
                true);
            Optional<UUID> id = NBTConverter.UuidValueType.QUEST.tryReadId(tag);
            if (!id.isPresent()) continue;
            IQuest quest = QuestDatabase.INSTANCE.get(id.get());
            String type = IQuest.RequirementType.from(tag.hasKey("type") ? tag.getByte("type") : 0)
                .name()
                .toLowerCase();
            out.addProperty(id(id.get()) + (quest == null ? "" : " " + plain(name(quest))), type);
        }
        return out;
    }

    /** A subtree in the file form with its :type suffixes taken off, and its lists as lists again. */
    private static JsonElement untypedDeep(JsonElement e) {
        if (e == null || !e.isJsonObject()) return e;
        Map<String, JsonElement> fields = untyped(e.getAsJsonObject());
        boolean list = !fields.isEmpty();
        int expected = 0;
        for (String key : fields.keySet()) {
            if (!key.equals(String.valueOf(expected++))) list = false;
        }
        if (list) {
            com.google.gson.JsonArray out = new com.google.gson.JsonArray();
            for (JsonElement item : fields.values()) out.add(untypedDeep(item));
            return out;
        }
        JsonObject out = new JsonObject();
        for (Map.Entry<String, JsonElement> field : fields.entrySet()) {
            out.add(field.getKey(), untypedDeep(field.getValue()));
        }
        return out;
    }

    private static Map<String, JsonElement> untyped(JsonObject object) {
        Map<String, JsonElement> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : object.entrySet()) {
            String key = e.getKey();
            int colon = key.lastIndexOf(':');
            if (colon > 0 && key.substring(colon + 1)
                .matches("\\d+")) key = key.substring(0, colon);
            out.put(key, e.getValue());
        }
        return out;
    }

    private static List<Object> clip(List<Object> rows) {
        if (rows.size() <= MAX_CHANGES) return rows;
        List<Object> out = new ArrayList<>(rows.subList(0, MAX_CHANGES));
        out.add("... " + (rows.size() - MAX_CHANGES) + " more");
        return out;
    }

    /** Gson to the plain maps, lists, strings, longs and doubles a reply is made of. */
    static Object plainJson(JsonElement e) {
        if (e == null || e.isJsonNull()) return null;
        if (e.isJsonPrimitive()) {
            JsonPrimitive p = e.getAsJsonPrimitive();
            if (p.isBoolean()) return p.getAsBoolean();
            if (p.isString()) return p.getAsString();
            Number n = p.getAsNumber();
            String text = n.toString();
            if (text.contains(".") || text.contains("E") || text.contains("N") || text.contains("I")) {
                return n.doubleValue();
            }
            return n.longValue();
        }
        if (e.isJsonArray()) {
            List<Object> out = new ArrayList<>();
            for (JsonElement item : e.getAsJsonArray()) out.add(plainJson(item));
            return out;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : e.getAsJsonObject()
            .entrySet()) out.put(entry.getKey(), plainJson(entry.getValue()));
        return out;
    }

    private static Object plainNbt(NBTTagCompound tag) {
        return plainJson(NBTConverter.NBTtoJSON_Compound(tag, new JsonObject(), false));
    }

    // ---- quest-delete ----

    private static Object delete(Map<String, Object> args) throws Exception {
        Map.Entry<UUID, IQuest> e = findQuest((String) args.get("quest"));
        List<Object> lines = new ArrayList<>();
        for (Map.Entry<UUID, IQuestLine> l : linesOf(e.getKey())) lines.add(plain(name(l.getValue())));
        List<Object> dependents = new ArrayList<>();
        for (Map.Entry<UUID, IQuest> other : QuestDatabase.INSTANCE.entrySet()) {
            if (other.getValue()
                .getRequirements()
                .contains(e.getKey())) dependents.add(plain(name(other.getValue())) + " (" + id(other.getKey()) + ")");
        }
        NetQuestEdit.deleteQuests(Collections.singletonList(e.getKey()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id(e.getKey()));
        out.put("name", plain(name(e.getValue())));
        out.put("lines", lines);
        out.put("wasPrerequisiteOf", dependents);
        return withSave(out, args);
    }

    // ---- quest-line ----

    private static QuestLine copy(IQuestLine line) {
        QuestLine work = new QuestLine();
        work.readFromNBT(line.writeToNBT(new NBTTagCompound(), false), false);
        return work;
    }

    /** NetChapterEdit's edit action: the line reads the editor's copy back in and every client gets it. */
    private static void commitLine(UUID id, IQuestLine line, QuestLine work) {
        line.readFromNBT(work.writeToNBT(new NBTTagCompound(), false), false);
        SaveLoadHandler.INSTANCE.markDirty();
        NetChapterSync.sendSync(null, Collections.singletonList(id));
    }

    private static Object line(Map<String, Object> args) throws Exception {
        boolean create = Boolean.TRUE.equals(args.get("create"));
        if (create && args.get("name") == null) throw new CommandException("bad_args", "create needs --name");
        if (!create && args.get("line") == null)
            throw new CommandException("bad_args", "give --line, or --create with --name");
        Map.Entry<UUID, IQuestLine> line = create ? null : findLine((String) args.get("line"));
        QuestLine work = create ? new QuestLine() : copy(line.getValue());
        if (args.get("name") != null) work.setProperty(NativeProps.NAME, (String) args.get("name"));
        if (args.get("desc") != null)
            work.setProperty(NativeProps.DESC, ((String) args.get("desc")).replace("\\n", "\n"));
        if (args.get("icon") != null) work.setProperty(NativeProps.ICON, stack((String) args.get("icon")));
        if (args.get("quest") != null) {
            Map.Entry<UUID, IQuest> quest = findQuest((String) args.get("quest"));
            IQuestLineEntry placed = work.get(quest.getKey());
            if (Boolean.TRUE.equals(args.get("remove"))) {
                if (placed == null) throw new CommandException("not_found", "that quest isn't in this line");
                work.remove(quest.getKey());
            } else if (placed == null) {
                int size = args.get("size") == null ? 24 : ((Long) args.get("size")).intValue();
                work.put(quest.getKey(), new QuestLineEntry(intOr(args, "x", 0), intOr(args, "y", 0), size, size));
            } else {
                placed.setPosition(intOr(args, "x", placed.getPosX()), intOr(args, "y", placed.getPosY()));
                if (args.get("size") != null) {
                    int size = ((Long) args.get("size")).intValue();
                    placed.setSize(size, size);
                }
            }
        } else if (Boolean.TRUE.equals(args.get("remove")) || args.get("x") != null || args.get("y") != null) {
            throw new CommandException("bad_args", "say which quest with --quest");
        }
        List<Object> changes = new ArrayList<>();
        if (create) {
            // NetChapterEdit's create action, as the line editor's new line button sends it. Only now, so an argument
            // that's refused doesn't leave an empty line behind.
            UUID id = QuestLineDatabase.INSTANCE.generateKey();
            IQuestLine made = QuestLineDatabase.INSTANCE.createNew(id);
            SaveLoadHandler.INSTANCE.markDirty();
            NetChapterSync.sendSync(null, Collections.singletonList(id));
            line = entry(id, made);
            changes.add(change("line", null, "created"));
        }
        UUID lineId = line.getKey();
        IQuestLine live = line.getValue();
        List<Object> edits = lineChanges(live, work);
        if (!edits.isEmpty()) commitLine(lineId, live, work);
        changes.addAll(edits);
        if (args.get("order") != null) {
            List<UUID> order = new ArrayList<>();
            for (Map.Entry<UUID, IQuestLine> e : QuestLineDatabase.INSTANCE.getOrderedEntries()) order.add(e.getKey());
            int from = order.indexOf(lineId);
            int to = Math.min(((Long) args.get("order")).intValue(), order.size() - 1);
            if (from != to) {
                // NetChapterEdit's reorder action.
                order.remove(lineId);
                order.add(to, lineId);
                for (int n = 0; n < order.size(); n++) QuestLineDatabase.INSTANCE.setOrderIndex(order.get(n), n);
                SaveLoadHandler.INSTANCE.markDirty();
                NetChapterSync.sendSync(null, null);
                changes.add(change("order", (long) from, (long) to));
            }
        }
        Map<String, Object> out = describeLine(lineId, QuestLineDatabase.INSTANCE.get(lineId));
        if (!changes.isEmpty()) out.put("changes", clip(changes));
        return changes.isEmpty() ? out : withSave(out, args);
    }

    private static int intOr(Map<String, Object> args, String name, int otherwise) {
        Object value = args.get(name);
        return value == null ? otherwise : ((Long) value).intValue();
    }

    private static Map<String, Object> change(String path, Object before, Object after) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("path", path);
        row.put("before", before);
        row.put("after", after);
        return row;
    }

    /** By quest rather than by list index, which would shift every entry after a new one. */
    private static List<Object> lineChanges(IQuestLine before, IQuestLine after) {
        List<Object> out = new ArrayList<>();
        for (Object row : diff(
            before.writeToNBT(new NBTTagCompound(), true),
            after.writeToNBT(new NBTTagCompound(), true))) out.add(row);
        Set<UUID> ids = new LinkedHashSet<>(before.keySet());
        ids.addAll(after.keySet());
        for (UUID id : ids) {
            Object was = placement(before.get(id));
            Object now = placement(after.get(id));
            if (String.valueOf(was)
                .equals(String.valueOf(now))) continue;
            IQuest quest = QuestDatabase.INSTANCE.get(id);
            out.add(change("quest " + id(id) + (quest == null ? "" : " " + plain(name(quest))), was, now));
        }
        return out;
    }

    private static Object placement(IQuestLineEntry entry) {
        if (entry == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("x", (long) entry.getPosX());
        out.put("y", (long) entry.getPosY());
        out.put("size", (long) entry.getSize());
        return out;
    }

    private static Map<String, Object> describeLine(UUID id, IQuestLine line) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id(id));
        out.put("name", name(line));
        out.put("desc", line.getProperty(NativeProps.DESC));
        out.put("icon", itemSpec(line.getProperty(NativeProps.ICON)));
        out.put("order", (long) QuestLineDatabase.INSTANCE.getOrderIndex(id));
        List<Map.Entry<UUID, IQuestLineEntry>> placed = new ArrayList<>(line.entrySet());
        placed.sort(
            Comparator.comparingInt(
                (Map.Entry<UUID, IQuestLineEntry> e) -> e.getValue()
                    .getPosY())
                .thenComparingInt(
                    e -> e.getValue()
                        .getPosX()));
        List<Object> quests = new ArrayList<>();
        for (Map.Entry<UUID, IQuestLineEntry> e : placed) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id(e.getKey()));
            IQuest quest = QuestDatabase.INSTANCE.get(e.getKey());
            row.put("name", quest == null ? null : plain(name(quest)));
            row.put(
                "x",
                (long) e.getValue()
                    .getPosX());
            row.put(
                "y",
                (long) e.getValue()
                    .getPosY());
            row.put(
                "size",
                (long) e.getValue()
                    .getSize());
            quests.add(row);
        }
        out.put("quests", quests);
        return out;
    }

    // ---- quest-save and quest-load ----

    static File defaultQuests() {
        return new File(BQ_Settings.defaultDir, QuestCommandDefaults.DEFAULT_FILE).getAbsoluteFile();
    }

    /** Collects BetterQuesting's chat replies, which is the only place its commands say they failed. */
    private static final class Replies implements ICommandSender {

        final List<String> keys = new ArrayList<>();

        @Override
        public String getCommandSenderName() {
            return "Marionette";
        }

        @Override
        public IChatComponent func_145748_c_() {
            return new ChatComponentText("Marionette");
        }

        @Override
        public void addChatMessage(IChatComponent message) {
            keys.add(
                message instanceof ChatComponentTranslation ? ((ChatComponentTranslation) message).getKey()
                    : message.getUnformattedText());
        }

        @Override
        public boolean canCommandSenderUseCommand(int level, String command) {
            return true;
        }

        @Override
        public ChunkCoordinates getPlayerCoordinates() {
            return new ChunkCoordinates(0, 0, 0);
        }

        @Override
        public World getEntityWorld() {
            return MinecraftServer.getServer().worldServers[0];
        }

        void check(String what) {
            for (String key : keys) {
                if (key.contains("cmd.error") || key.endsWith(".none")) {
                    throw new CommandException(
                        "bq_failed",
                        "BetterQuesting's " + what + " failed (" + key + "), its reason is in the log");
                }
            }
        }
    }

    private static Object save(Map<String, Object> args) throws IOException {
        File dir = defaultQuests();
        File target = args.get("to") == null ? null : new File((String) args.get("to")).getCanonicalFile();
        if (target != null) checkReplaceable(target, dir, "to");
        long started = System.currentTimeMillis();
        long deadline = started + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        // Each line's QuestLine.json and entries, each quest, QuestSettings.json and QuestLinesOrder.txt.
        long expected = 2 + QuestDatabase.INSTANCE.size();
        for (IQuestLine line : QuestLineDatabase.INSTANCE.values()) expected += 1 + line.size();
        long wanted = expected;
        Replies replies = new Replies();
        QuestCommandDefaults.save(replies, null, dir);
        replies.check("default save");
        boolean lang = Boolean.TRUE.equals(args.get("lang"));
        return new Deferred() {

            private long nextLook;

            @Override
            public Object poll(com.gtnewhorizons.marionettenh.network.Dispatcher.Phase phase) throws Exception {
                long now = System.currentTimeMillis();
                if (now < nextLook) return null;
                nextLook = now + 200;
                // The files are written on BetterQuesting's own IO threads, each to a .tmp first.
                long[] counted = countFiles(dir);
                if (counted[1] > 0 || counted[0] < wanted) {
                    if (now > deadline) {
                        throw new CommandException(
                            "timeout",
                            counted[0] + " of " + wanted + " files written, " + counted[1] + " still being written");
                    }
                    return null;
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("dir", dir.getPath());
                out.put("quests", (long) QuestDatabase.INSTANCE.size());
                out.put("lines", (long) QuestLineDatabase.INSTANCE.size());
                out.put("files", counted[0]);
                if (lang) {
                    Replies langReplies = new Replies();
                    QuestCommandDefaults.exportLang(langReplies, null, dir);
                    langReplies.check("exportlang");
                    out.put("langFile", new File(dir, QuestCommandDefaults.LANG_FILE).getPath());
                }
                if (target != null) out.putAll(mirror(dir, target));
                out.put("seconds", (System.currentTimeMillis() - started) / 1000.0);
                return out;
            }
        };
    }

    /**
     * Files done and files still being written. BetterQuesting's IO threads move .tmp files away while this looks, so
     * it lists with File, which just leaves out what has gone rather than throwing.
     */
    private static long[] countFiles(File dir) {
        long[] out = new long[2];
        File[] inside = dir.listFiles();
        if (inside == null) return out;
        for (File file : inside) {
            if (file.isDirectory()) {
                long[] below = countFiles(file);
                out[0] += below[0];
                out[1] += below[1];
            } else if (file.getName()
                .endsWith(".tmp")) out[1]++;
            else out[0]++;
        }
        return out;
    }

    /** Only ever deletes a folder that is a quest database already, or empty, and never the game's own. */
    private static void checkReplaceable(File folder, File own, String what) throws IOException {
        File mine = own.getCanonicalFile();
        File it = folder.getCanonicalFile();
        if (it.equals(mine) || it.toPath()
            .startsWith(mine.toPath())
            || mine.toPath()
                .startsWith(it.toPath())) {
            throw new CommandException("bad_args", what + " can't be the game's own DefaultQuests or hold it");
        }
        if (!it.exists()) return;
        if (!it.isDirectory()) throw new CommandException("bad_args", it + " isn't a folder");
        String[] inside = it.list();
        if (inside == null || inside.length == 0) return;
        if (!new File(it, QuestCommandDefaults.SETTINGS_FILE).isFile()) {
            throw new CommandException(
                "not_a_database",
                it + " has files in it but no "
                    + QuestCommandDefaults.SETTINGS_FILE
                    + ", so it isn't a quest database and I won't replace it");
        }
    }

    /**
     * Leaves the target exactly as deleting it and copying the save in would, which is what the modpack's readme asks
     * for, never a merge. Only files whose bytes differ are written, which is most of the time a handful, rather than
     * rewriting several thousand. Changes are counted the way git on this machine sees them: Windows and macOS don't
     * tell file names apart by case, so a quest whose name only changed case keeps its file, and line endings don't
     * count since BetterQuesting writes the system's own and git's normalising hides that.
     */
    private static Map<String, Object> mirror(File from, File to) throws IOException {
        Files.createDirectories(to.toPath());
        boolean ignoreCase = new File(to, "QUESTSETTINGS.JSON").isFile()
            || new File(from, "QUESTSETTINGS.JSON").isFile();
        Map<String, Path> existing = new TreeMap<>();
        for (Path path : files(to.toPath())) {
            String rel = relative(to.toPath(), path);
            existing.put(ignoreCase ? rel.toLowerCase() : rel, path);
        }
        List<String> added = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        List<String> renamedCase = new ArrayList<>();
        Path root = from.toPath();
        for (Path source : files(root)) {
            String rel = relative(root, source);
            if (rel.endsWith(".tmp") || rel.equals(QuestCommandDefaults.LANG_FILE)) continue;
            byte[] bytes = Files.readAllBytes(source);
            Path old = existing.remove(ignoreCase ? rel.toLowerCase() : rel);
            if (old == null) {
                Path dest = to.toPath()
                    .resolve(rel);
                Files.createDirectories(dest.getParent());
                Files.write(dest, bytes);
                added.add(rel);
                continue;
            }
            String oldRel = relative(to.toPath(), old);
            if (!oldRel.equals(rel)) renamedCase.add(oldRel + " -> " + rel);
            byte[] before = Files.readAllBytes(old);
            if (java.util.Arrays.equals(before, bytes)) continue;
            Files.write(old, bytes);
            if (!java.util.Arrays.equals(withoutCarriageReturns(before), withoutCarriageReturns(bytes)))
                changed.add(rel);
        }
        for (Path gone : existing.values()) {
            Files.delete(gone);
            removed.add(relative(to.toPath(), gone));
        }
        removeEmptyFolders(to);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("target", to.getPath());
        out.put("added", (long) added.size());
        out.put("removed", (long) removed.size());
        out.put("changed", (long) changed.size());
        if (!added.isEmpty()) out.put("addedFiles", firstFew(added));
        if (!removed.isEmpty()) out.put("removedFiles", firstFew(removed));
        if (!changed.isEmpty()) out.put("changedFiles", firstFew(changed));
        if (!renamedCase.isEmpty()) out.put("caseOnlyRenames", firstFew(renamedCase));
        return out;
    }

    private static List<Path> files(Path root) throws IOException {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(root)) return out;
        try (Stream<Path> paths = Files.walk(root)) {
            paths.filter(Files::isRegularFile)
                .forEach(out::add);
        }
        return out;
    }

    private static String relative(Path root, Path path) {
        return root.relativize(path)
            .toString()
            .replace('\\', '/');
    }

    private static void removeEmptyFolders(File dir) {
        File[] inside = dir.listFiles();
        if (inside == null) return;
        for (File file : inside) {
            if (!file.isDirectory()) continue;
            removeEmptyFolders(file);
            String[] left = file.list();
            if (left != null && left.length == 0) file.delete();
        }
    }

    private static List<Object> firstFew(List<String> paths) {
        List<Object> out = new ArrayList<>();
        for (String path : paths) {
            if (out.size() >= MAX_LISTED) {
                out.add("... " + (paths.size() - MAX_LISTED) + " more");
                break;
            }
            out.add(path);
        }
        return out;
    }

    private static byte[] withoutCarriageReturns(byte[] bytes) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(bytes.length);
        for (byte b : bytes) {
            if (b != 13) out.write(b);
        }
        return out.toByteArray();
    }

    private static void deleteTree(File dir) throws IOException {
        if (!dir.exists()) return;
        try (Stream<Path> paths = Files.walk(dir.toPath())) {
            List<Path> all = new ArrayList<>();
            paths.forEach(all::add);
            Collections.reverse(all);
            for (Path path : all) Files.delete(path);
        }
    }

    /** template.lang is generated by the modpack's CI and the readme says never to commit it. */
    private static void copyTree(File from, File to, boolean skipLang) throws IOException {
        Path root = from.toPath();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                String name = path.getFileName()
                    .toString();
                if (name.endsWith(".tmp")) continue;
                if (skipLang && name.equals(QuestCommandDefaults.LANG_FILE)
                    && path.getParent()
                        .equals(root))
                    continue;
                Path dest = to.toPath()
                    .resolve(root.relativize(path));
                if (Files.isDirectory(path)) Files.createDirectories(dest);
                else Files.copy(path, dest, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static Object load(Map<String, Object> args) throws IOException {
        File dir = defaultQuests();
        Map<String, Object> out = new LinkedHashMap<>();
        if (args.get("from") != null) {
            File source = new File((String) args.get("from")).getCanonicalFile();
            if (!new File(source, QuestCommandDefaults.SETTINGS_FILE).isFile()) {
                throw new CommandException(
                    "not_a_database",
                    source + " has no " + QuestCommandDefaults.SETTINGS_FILE + ", so it isn't a quest database");
            }
            checkReplaceable(dir, source, "the game's DefaultQuests");
            deleteTree(dir);
            copyTree(source, dir, false);
            out.put("copiedFrom", source.getPath());
        }
        Replies replies = new Replies();
        QuestCommandDefaults.load(replies, null, dir, false);
        replies.check("default load");
        if (args.get("edit-mode") != null) {
            QuestSettings.INSTANCE.setProperty(NativeProps.EDIT_MODE, (Boolean) args.get("edit-mode"));
            SaveLoadHandler.INSTANCE.markDirty();
            NetSettingSync.sendSync(null);
        }
        out.put("dir", dir.getPath());
        out.put("quests", (long) QuestDatabase.INSTANCE.size());
        out.put("lines", (long) QuestLineDatabase.INSTANCE.size());
        out.put("editMode", QuestSettings.INSTANCE.getProperty(NativeProps.EDIT_MODE));
        return out;
    }

    /** With --save, the reply waits for the files and carries quest-save's own reply. */
    private static Object withSave(Map<String, Object> out, Map<String, Object> args) throws IOException {
        if (!Boolean.TRUE.equals(args.get("save"))) return out;
        Map<String, Object> saveArgs = new LinkedHashMap<>();
        saveArgs.put("timeout", args.get("timeout"));
        Deferred saving = (Deferred) save(saveArgs);
        return (Deferred) phase -> {
            Object saved = saving.poll(phase);
            if (saved == null) return null;
            out.put("saved", saved);
            return out;
        };
    }
}
