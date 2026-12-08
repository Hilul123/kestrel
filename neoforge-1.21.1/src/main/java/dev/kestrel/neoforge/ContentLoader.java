package dev.kestrel.neoforge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.color.item.ItemColors;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import net.neoforged.neoforge.client.extensions.common.ClientExtensionsManager;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.CreativeModeTabRegistry;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeModificationEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.registries.GameData;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Milestone 3: the parts of NeoForge's startup that a content mod (blocks, items, entities,
 * menus, network payloads) needs, replayed for one late mod at the title screen.
 *
 * <p>NeoForge itself unfreezes and refreezes registries whenever it syncs with a server, so the
 * registry side is the same machinery it already trusts. What can't be undone is adding the
 * entries: once a content mod is in, it stays until the game restarts.
 */
final class ContentLoader {
    private ContentLoader() {}

    /** Fires one RegisterEvent per registry, in NeoForge's order, to the given containers only. */
    static void registerContent(List<HotModContainer> containers) throws Exception {
        Constructor<RegisterEvent> ctor = RegisterEvent.class.getDeclaredConstructor(ResourceKey.class, Registry.class);
        ctor.setAccessible(true);
        Set<ResourceLocation> blocksBefore = new HashSet<>(BuiltInRegistries.BLOCK.keySet());
        Set<ResourceLocation> itemsBefore = new HashSet<>(BuiltInRegistries.ITEM.keySet());

        GameData.unfreezeData();
        try {
            for (ResourceLocation name : GameData.getRegistrationOrder()) {
                Registry<?> registry = BuiltInRegistries.REGISTRY.get(name);
                if (registry == null) continue;
                RegisterEvent event = ctor.newInstance(ResourceKey.createRegistryKey(name), registry);
                for (HotModContainer c : containers) post(c, event);
            }
        } finally {
            // Always refreeze: this also snapshots the registries (used for server sync and for
            // reverting after leaving a world) and fires the "bake" callbacks that rebuild the
            // block state ID map and other caches.
            GameData.freezeData();
        }

        entityAttributes(containers);
        for (HotModContainer c : containers) {
            post(c, newInternal(RegisterCapabilitiesEvent.class));
            payloads(c);
        }
        CreativeModeTabRegistry.sortTabs();
        Reflect.set(CreativeModeTabs.class, null, "CACHED_PARAMETERS", null); // rebuild tab contents on next open
        clientContent(containers, blocksBefore, itemsBefore);
    }

    /** Same as CommonHooks.modifyAttributes, for the new mods only. */
    private static void entityAttributes(List<HotModContainer> containers) {
        Map<EntityType<? extends LivingEntity>, AttributeSupplier> forge = Reflect.get(CommonHooks.class, null, "FORGE_ATTRIBUTES");
        Map<EntityType<? extends LivingEntity>, AttributeSupplier.Builder> mods = new HashMap<>();
        for (HotModContainer c : containers) {
            post(c, new EntityAttributeCreationEvent(forge));
            post(c, new EntityAttributeModificationEvent(mods));
        }
        mods.forEach((type, builder) -> {
            AttributeSupplier existing = DefaultAttributes.getSupplier(type);
            AttributeSupplier.Builder merged = existing != null ? new AttributeSupplier.Builder(existing) : new AttributeSupplier.Builder();
            merged.combine(builder);
            forge.put(type, merged.build());
        });
    }

    /** NeoForge closes payload registration after startup; reopen it briefly for this mod. */
    private static void payloads(HotModContainer c) {
        Reflect.set(NetworkRegistry.class, null, "setup", false);
        try {
            post(c, new RegisterPayloadHandlersEvent());
        } finally {
            Reflect.set(NetworkRegistry.class, null, "setup", true);
        }
    }

    /** Client registrations NeoForge only fires once, during game construction. */
    private static void clientContent(List<HotModContainer> containers, Set<ResourceLocation> blocksBefore,
                                      Set<ResourceLocation> itemsBefore) throws Exception {
        Minecraft mc = Minecraft.getInstance();
        ItemColors itemColors = Reflect.get(Minecraft.class, mc, "itemColors");
        Map<?, ?> screens = Reflect.get(MenuScreens.class, null, "SCREENS");
        for (HotModContainer c : containers) {
            post(c, newInternal(RegisterClientExtensionsEvent.class));
            post(c, new EntityRenderersEvent.RegisterLayerDefinitions());
            post(c, new EntityRenderersEvent.RegisterRenderers());
            post(c, new RegisterColorHandlersEvent.Block(mc.getBlockColors()));
            post(c, new RegisterColorHandlersEvent.Item(itemColors, mc.getBlockColors()));
            post(c, new RegisterParticleProvidersEvent(mc.particleEngine));
            @SuppressWarnings({ "unchecked", "rawtypes" })
            RegisterMenuScreensEvent menus = new RegisterMenuScreensEvent((Map) screens);
            post(c, menus);
        }
        legacyClientExtensions(blocksBefore, itemsBefore);
    }

    /** The deprecated Block/Item#initializeClient path, which ClientExtensionsManager.earlyInit runs at startup. */
    @SuppressWarnings({ "removal", "deprecation" })
    private static void legacyClientExtensions(Set<ResourceLocation> blocksBefore, Set<ResourceLocation> itemsBefore) {
        Map<Block, Object> blockExt = Reflect.get(ClientExtensionsManager.class, null, "BLOCK_EXTENSIONS");
        Map<Item, Object> itemExt = Reflect.get(ClientExtensionsManager.class, null, "ITEM_EXTENSIONS");
        for (var e : BuiltInRegistries.BLOCK.entrySet()) {
            if (blocksBefore.contains(e.getKey().location())) continue;
            Block block = e.getValue();
            block.initializeClient((Consumer<net.neoforged.neoforge.client.extensions.common.IClientBlockExtensions>)
                    ext -> blockExt.putIfAbsent(block, ext));
        }
        for (var e : BuiltInRegistries.ITEM.entrySet()) {
            if (itemsBefore.contains(e.getKey().location())) continue;
            Item item = e.getValue();
            item.initializeClient((Consumer<net.neoforged.neoforge.client.extensions.common.IClientItemExtensions>)
                    ext -> itemExt.putIfAbsent(item, ext));
        }
    }

    private static <T> T newInternal(Class<T> type) {
        try {
            Constructor<T> c = type.getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Kestrel can't create " + type.getSimpleName(), e);
        }
    }

    private static void post(HotModContainer c, Event e) {
        NeoForgeBridge.postTo(c, e);
    }
}
