package dev.kestrel.neoforge.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * The two optional packets behind the "Server info" screen. The client asks while the screen is
 * open; a server with Kestrel answers with lines of "section TAB label TAB value". Both are
 * registered as optional, so Kestrel clients and servers still connect to anything without them.
 */
public final class ServerInfoPayloads {
    private ServerInfoPayloads() {}

    /** Client to server: "send me the server info". */
    public record Request() implements CustomPacketPayload {
        public static final Request INSTANCE = new Request();
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("kestrel", "server_info_request"));
        public static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<Request> type() {
            return TYPE;
        }
    }

    /** Server to client: the info, or a single line saying why there is none. */
    public record Info(List<String> lines) implements CustomPacketPayload {
        public static final Type<Info> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("kestrel", "server_info"));
        public static final StreamCodec<ByteBuf, Info> CODEC = ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list(512))
                .map(Info::new, Info::lines);

        @Override
        public Type<Info> type() {
            return TYPE;
        }
    }

    /** What the client last received (plain data, safe to touch from common code). */
    public static volatile List<String> latest = List.of();
    public static volatile long latestAtNanos;
}
