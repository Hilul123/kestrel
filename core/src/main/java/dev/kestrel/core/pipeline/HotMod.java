package dev.kestrel.core.pipeline;

import dev.kestrel.core.classify.Classification;
import dev.kestrel.core.classify.HotLoadTier;
import dev.kestrel.core.load.HotModClassLoader;

/** A jar Kestrel loaded after startup, plus what is needed to switch it off again. */
public record HotMod(Classification classification, HotLoadTier tier, HotModClassLoader classLoader,
                     HotModClassLoader.PreloadResult preload) {
    public String primaryModId() { return classification.jar().mods().get(0).modId(); }
}
