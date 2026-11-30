package stillwild.questgivers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Loads and saves the mod's data as one JSON file in the world folder. Server thread only. */
public final class Store {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path file;
    public Model.Data data = new Model.Data();
    private boolean dirty;

    public Store(Path file) {
        this.file = file;
    }

    public void load() {
        try {
            if (Files.exists(file)) {
                Model.Data d = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Model.Data.class);
                if (d != null) {
                    data = d;
                }
            }
        } catch (IOException | RuntimeException e) {
            QuestGivers.LOG.error("Could not read {}: {}. Starting with empty quest data.", file, e.toString());
        }
    }

    public void markDirty() {
        dirty = true;
    }

    public void saveIfDirty() {
        if (!dirty) {
            return;
        }
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(data), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
        } catch (IOException e) {
            QuestGivers.LOG.error("Could not save {}: {}", file, e.toString());
        }
    }
}
