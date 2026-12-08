package dev.kestrel.core.classify;

import java.util.Map;
import java.util.Set;

/**
 * Type names that move a mod into a stricter tier. Covers NeoForge 21.1 (Minecraft 1.21.1) and 26.x names; they
 * change between Minecraft versions, so this table is the one place to update when porting.
 */
final class Signals {
    private Signals() {}

    static final String NF = "net/neoforged/neoforge/";

    /**
     * Creating whole new registries or data map types: the set of registries is fixed once the
     * game has started (and is negotiated with servers), so these need a restart.
     */
    static final Map<String, String> RESTART_TYPES = Map.of(
            NF + "registries/NewRegistryEvent", "creates new registries",
            NF + "registries/DataPackRegistryEvent$NewRegistry", "creates new data pack registries",
            NF + "registries/datamaps/RegisterDataMapTypesEvent", "registers new data map types");

    /** Registering into registries, sync'd data or network channels: only safe with no world loaded. */
    static final Map<String, String> MAIN_MENU_TYPES = Map.ofEntries(
            Map.entry(NF + "registries/DeferredRegister", "adds registry entries (DeferredRegister)"),
            Map.entry(NF + "registries/DeferredRegister$Blocks", "adds blocks"),
            Map.entry(NF + "registries/DeferredRegister$Items", "adds items"),
            Map.entry(NF + "registries/DeferredRegister$DataComponents", "adds data components"),
            Map.entry(NF + "registries/DeferredRegister$Entities", "adds entity types"),
            Map.entry(NF + "registries/RegisterEvent", "adds registry entries (RegisterEvent)"),
            Map.entry(NF + "network/event/RegisterPayloadHandlersEvent", "registers network payloads"),
            Map.entry(NF + "network/registration/PayloadRegistrar", "registers network payloads"),
            Map.entry(NF + "capabilities/RegisterCapabilitiesEvent", "registers capabilities"),
            Map.entry(NF + "event/entity/EntityAttributeCreationEvent", "creates entity attributes"),
            Map.entry(NF + "event/AddReloadListenerEvent", "adds server data reload listeners"), // 21.1
            Map.entry(NF + "event/AddServerReloadListenersEvent", "adds server data reload listeners")); // 21.4+

    /**
     * Mod-bus client events that Kestrel can fire late for a single mod while a world is open.
     * Anything else matching {@link #isClientRegistrationEvent} needs the title-screen path,
     * which does a full resource reload.
     */
    static final Set<String> LIVE_SUPPORTED_CLIENT_EVENTS = Set.of(
            NF + "client/event/RegisterKeyMappingsEvent",
            NF + "client/event/RegisterGuiLayersEvent",
            NF + "client/event/AddClientReloadListenersEvent",
            NF + "client/event/RegisterClientReloadListenersEvent",
            // Game-bus event, fired whenever the client command tree is rebuilt (e.g. on join).
            NF + "client/event/RegisterClientCommandsEvent");

    /** References that show a mod does work on the logical server. */
    static boolean isServerSideType(String type) {
        return MAIN_MENU_TYPES.containsKey(type)
                || type.startsWith(NF + "event/server/")
                || type.equals(NF + "event/RegisterCommandsEvent")
                || type.equals(NF + "event/tick/ServerTickEvent")
                || type.startsWith(NF + "event/tick/ServerTickEvent$")
                || type.equals(NF + "event/AddReloadListenerEvent");
    }

    static boolean isClientRegistrationEvent(String type) {
        if (!type.startsWith(NF + "client/event/")) return false;
        String simple = type.substring(type.lastIndexOf('/') + 1);
        return simple.contains("Register") || simple.startsWith("ModelEvent") || simple.startsWith("EntityRenderersEvent");
    }
}
