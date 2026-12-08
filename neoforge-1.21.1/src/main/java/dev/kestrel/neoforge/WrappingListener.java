package dev.kestrel.neoforge;

import net.neoforged.bus.IWrapperListener;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventListener;

/**
 * An event listener that runs {@code body} around another listener. It keeps the bus's
 * {@link IWrapperListener} contract: for events that can't be cancelled the bus asks for the
 * listener "without check" (a {@code @SubscribeEvent} listener otherwise casts every event to
 * ICancellableEvent), so the wrapper hands out a wrapped copy of the inner listener's unchecked form.
 */
final class WrappingListener extends EventListener implements IWrapperListener {
    interface Body {
        void run(EventListener inner, Event event);
    }

    final EventListener inner;
    private final Body body;

    WrappingListener(EventListener inner, Body body) {
        this.inner = inner;
        this.body = body;
    }

    @Override
    public void invoke(Event event) {
        body.run(inner, event);
    }

    @Override
    public EventListener getWithoutCheck() {
        return inner instanceof IWrapperListener w ? new WrappingListener(w.getWithoutCheck(), body) : this;
    }

    @Override
    public String toString() {
        return "Kestrel(" + inner + ")";
    }
}
