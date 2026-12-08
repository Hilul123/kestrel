package dev.kestrel.neoforge;

import net.neoforged.bus.ConsumerEventHandler;
import net.neoforged.bus.IWrapperListener;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventListener;
import net.neoforged.bus.api.ICancellableEvent;

/**
 * Builds an event listener that runs {@code body} around another listener.
 * <p>
 * The bus normally asks a {@code @SubscribeEvent} listener for its "without check" form when the
 * event can't be cancelled; the checked form casts every event to ICancellableEvent. A wrapper
 * hides that, so the wrapper picks the right form itself for each event.
 */
final class WrappingListener {
    private WrappingListener() {}

    interface Body {
        void run(EventListener inner, Event event);
    }

    static EventListener wrap(EventListener inner, Body body) {
        EventListener unchecked = inner instanceof IWrapperListener w ? w.getWithoutCheck() : inner;
        return new ConsumerEventHandler(event ->
                body.run(event instanceof ICancellableEvent ? inner : unchecked, event));
    }
}
