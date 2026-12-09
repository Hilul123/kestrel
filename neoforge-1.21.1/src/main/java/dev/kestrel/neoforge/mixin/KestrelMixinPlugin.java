package dev.kestrel.neoforge.mixin;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * If Kestrel's master switch is off when the game starts ([general] enabled = false in
 * config/kestrel-common.toml), no Kestrel mixin is applied at all: Minecraft and other mods run
 * exactly as without Kestrel. Read from the file directly because configs load after mixins.
 */
public final class KestrelMixinPlugin implements IMixinConfigPlugin {
    private boolean enabled = true;

    @Override
    public void onLoad(String mixinPackage) {
        enabled = readMasterSwitch();
        System.setProperty("kestrel.hooks", enabled ? "on" : "off");
        if (!enabled) System.out.println("[Kestrel] switched off in config/kestrel-common.toml: no mixins applied");
    }

    static boolean readMasterSwitch() {
        try {
            Path dir;
            try {
                dir = net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get();
            } catch (Throwable notReady) {
                dir = Path.of("config");
            }
            Path file = dir.resolve("kestrel-common.toml");
            if (!Files.isReadable(file)) return true;
            boolean inGeneral = false;
            for (String raw : Files.readAllLines(file)) {
                String line = raw.strip();
                if (line.startsWith("[")) inGeneral = line.equals("[general]");
                else if (inGeneral && line.replace(" ", "").equals("enabled=false")) return false;
            }
        } catch (Throwable ignored) {
            // unreadable: behave as installed
        }
        return true;
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return enabled;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
