package dev.kestrel.neoforge;

import dev.kestrel.core.metadata.ModEntry;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.neoforgespi.language.IModInfo;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The mod container for a hot-loaded mod. Behaves like FML's own container for Java mods
 * (own mod event bus, constructor injection), but is created after startup.
 */
final class HotModContainer extends ModContainer {
    private final IEventBus eventBus;
    final List<Class<?>> modClasses = new ArrayList<>();

    HotModContainer(ModEntry entry) {
        super(modInfo(entry));
        this.eventBus = BusBuilder.builder()
                .setExceptionHandler((bus, event, listeners, index, t) ->
                        KestrelMod.LOG.error("Error in hot-loaded mod {} handling {}", modId, event, t))
                .markerType(IModBusEvent.class)
                .allowPerPhasePost()
                .build();
    }

    @Override
    public IEventBus getEventBus() {
        return eventBus;
    }

    /**
     * FML's ModInfo needs a parsed mod file we don't have, so the metadata is served by a
     * small proxy: id, name and version are real, everything else is empty.
     */
    private static IModInfo modInfo(ModEntry entry) {
        ArtifactVersion version = new DefaultArtifactVersion(entry.version());
        String name = entry.displayName() != null ? entry.displayName() : entry.modId();
        return (IModInfo) Proxy.newProxyInstance(IModInfo.class.getClassLoader(), new Class<?>[] { IModInfo.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getModId", "getNamespace" -> entry.modId();
                    case "getDisplayName" -> name;
                    case "getDescription" -> "Hot-loaded by Kestrel";
                    case "getVersion" -> version;
                    case "toString" -> "HotModInfo[" + entry.modId() + "]";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> emptyValue(method.getReturnType());
                });
    }

    private static Object emptyValue(Class<?> type) {
        if (type == Optional.class) return Optional.empty();
        if (type == List.class) return List.of();
        if (type == Map.class) return Map.of();
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        return null;
    }
}
