package com.github.z80z.elytratrail;

import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

public final class TrailNetwork {
    private static final String PROTOCOL = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(GeneratedMod.MOD_ID, "main"),
            () -> PROTOCOL,
            PROTOCOL::equals,
            PROTOCOL::equals
    );
    private static final String PALETTE_PROTOCOL = "1";
    private static final SimpleChannel PALETTE_CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(GeneratedMod.MOD_ID, "palette"),
            () -> PALETTE_PROTOCOL,
            TrailNetwork::acceptsPaletteVersion,
            TrailNetwork::acceptsPaletteVersion
    );
    private static final String GRADIENT_PROTOCOL = "1";
    private static final SimpleChannel GRADIENT_CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(GeneratedMod.MOD_ID, "gradient"),
            () -> GRADIENT_PROTOCOL,
            TrailNetwork::acceptsGradientVersion,
            TrailNetwork::acceptsGradientVersion
    );

    private TrailNetwork() {
    }

    private static boolean acceptsPaletteVersion(String version) {
        return PALETTE_PROTOCOL.equals(version) || NetworkRegistry.ABSENT.version().equals(version);
    }

    private static boolean acceptsGradientVersion(String version) {
        return GRADIENT_PROTOCOL.equals(version) || NetworkRegistry.ABSENT.version().equals(version);
    }

    public static void register() {
        CHANNEL.messageBuilder(TrailStatePacket.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(TrailStatePacket::encode)
                .decoder(TrailStatePacket::decode)
                .consumerMainThread(TrailStatePacket::handle)
                .add();
        PALETTE_CHANNEL.messageBuilder(TrailPalettePacket.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder(TrailPalettePacket::encode)
                .decoder(TrailPalettePacket::decode)
                .consumerMainThread(TrailPalettePacket::handle)
                .add();
        GRADIENT_CHANNEL.messageBuilder(GradientUploadPacket.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder(GradientUploadPacket::encode)
                .decoder(GradientUploadPacket::decode)
                .consumerNetworkThread(GradientUploadPacket::handle)
                .add();
        GRADIENT_CHANNEL.messageBuilder(GradientStatePacket.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(GradientStatePacket::encode)
                .decoder(GradientStatePacket::decode)
                .consumerNetworkThread(GradientStatePacket::handle)
                .add();
    }

    public static void sendToTracking(net.minecraft.world.entity.Entity entity, TrailStatePacket packet) {
        CHANNEL.send(net.minecraftforge.network.PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> entity), packet);
    }

    static boolean isPaletteSyncAvailable(Connection connection) {
        return connection != null && connection.isConnected() && PALETTE_CHANNEL.isRemotePresent(connection);
    }

    static boolean trySendPaletteColor(Connection connection, int color) {
        if (!isPaletteSyncAvailable(connection)) {
            return false;
        }
        PALETTE_CHANNEL.sendTo(new TrailPalettePacket(color), connection, NetworkDirection.PLAY_TO_SERVER);
        return true;
    }

    static boolean isGradientSyncAvailable(Connection connection) {
        return connection != null && connection.isConnected() && GRADIENT_CHANNEL.isRemotePresent(connection);
    }

    static boolean trySendGradient(Connection connection, TrailGradient gradient) {
        if (!isGradientSyncAvailable(connection)) {
            return false;
        }
        GRADIENT_CHANNEL.sendTo(new GradientUploadPacket(new GradientPayload(gradient)), connection,
                NetworkDirection.PLAY_TO_SERVER);
        return true;
    }

    static void sendGradientState(ServerPlayer recipient, ServerPlayer target, TrailGradient gradient) {
        Connection connection = recipient.connection == null ? null : recipient.connection.connection;
        if (isGradientSyncAvailable(connection)) {
            GRADIENT_CHANNEL.sendTo(new GradientStatePacket(target.getId(), target.getUUID(), new GradientPayload(gradient)),
                    connection, NetworkDirection.PLAY_TO_CLIENT);
        }
    }

    public record TrailStatePacket(int entityId, boolean active, boolean rocketBoost, double speed, int color) {
        private static void encode(TrailStatePacket packet, FriendlyByteBuf buffer) {
            buffer.writeVarInt(packet.entityId);
            buffer.writeBoolean(packet.active);
            buffer.writeBoolean(packet.rocketBoost);
            buffer.writeDouble(packet.speed);
            buffer.writeInt(packet.color);
        }

        private static TrailStatePacket decode(FriendlyByteBuf buffer) {
            return new TrailStatePacket(
                    buffer.readVarInt(),
                    buffer.readBoolean(),
                    buffer.readBoolean(),
                    buffer.readDouble(),
                    buffer.readInt()
            );
        }

        private static void handle(TrailStatePacket packet, Supplier<NetworkEvent.Context> contextSupplier) {
            NetworkEvent.Context context = contextSupplier.get();
            context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> ClientTrailPaletteSync.acceptState(context.getNetworkManager(), packet)));
            context.setPacketHandled(true);
        }
    }

    private record TrailPalettePacket(int color) {
        private static void encode(TrailPalettePacket packet, FriendlyByteBuf buffer) {
            buffer.writeInt(packet.color);
        }

        private static TrailPalettePacket decode(FriendlyByteBuf buffer) {
            return new TrailPalettePacket(buffer.readInt());
        }

        private static void handle(TrailPalettePacket packet, Supplier<NetworkEvent.Context> contextSupplier) {
            ServerPlayer sender = contextSupplier.get().getSender();
            int color = packet.color();
            if (sender != null && color >= -1 && color <= 0xFFFFFF) {
                TrailServerEvents.setPaletteOverride(sender, color);
            }
        }
    }

    // 色标数量和位置各一个字节，RGB 用 int 保留对非法高位的校验。
    private record GradientPayload(TrailGradient gradient) {
        private static final GradientPayload CLEAR = new GradientPayload(null);

        private void encode(FriendlyByteBuf buffer) {
            if (gradient == null) {
                buffer.writeByte(0);
                return;
            }
            buffer.writeByte(gradient.stops().size());
            for (TrailGradient.Stop stop : gradient.stops()) {
                buffer.writeByte(stop.position());
                buffer.writeInt(stop.rgb());
            }
        }

        private static GradientPayload decode(FriendlyByteBuf buffer) {
            if (!buffer.isReadable()) {
                return null;
            }
            int count = buffer.readUnsignedByte();
            if (count == 0) {
                return buffer.isReadable() ? null : CLEAR;
            }
            if (count < 2 || count > TrailGradient.MAX_STOPS
                    || buffer.readableBytes() != count * (Byte.BYTES + Integer.BYTES)) {
                return null;
            }
            try {
                List<TrailGradient.Stop> stops = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    stops.add(new TrailGradient.Stop(buffer.readUnsignedByte(), buffer.readInt()));
                }
                return new GradientPayload(new TrailGradient(stops));
            } catch (IllegalArgumentException invalidGradient) {
                return null;
            }
        }
    }

    private record GradientUploadPacket(GradientPayload payload) {
        private static void encode(GradientUploadPacket packet, FriendlyByteBuf buffer) {
            packet.payload.encode(buffer);
        }

        private static GradientUploadPacket decode(FriendlyByteBuf buffer) {
            return new GradientUploadPacket(GradientPayload.decode(buffer));
        }

        private static void handle(GradientUploadPacket packet, Supplier<NetworkEvent.Context> contextSupplier) {
            NetworkEvent.Context context = contextSupplier.get();
            context.setPacketHandled(true);
            if (packet.payload == null) {
                return;
            }
            context.enqueueWork(() -> {
                ServerPlayer sender = context.getSender();
                if (sender != null && sender.connection != null && sender.connection.connection == context.getNetworkManager()) {
                    TrailServerEvents.setGradientOverride(sender, packet.payload.gradient());
                }
            });
        }
    }

    private record GradientStatePacket(int entityId, UUID entityUuid, GradientPayload payload) {
        private static void encode(GradientStatePacket packet, FriendlyByteBuf buffer) {
            buffer.writeInt(packet.entityId);
            buffer.writeUUID(packet.entityUuid);
            packet.payload.encode(buffer);
        }

        private static GradientStatePacket decode(FriendlyByteBuf buffer) {
            if (buffer.readableBytes() < Integer.BYTES + 2 * Long.BYTES + Byte.BYTES) {
                return new GradientStatePacket(0, null, null);
            }
            return new GradientStatePacket(buffer.readInt(), buffer.readUUID(), GradientPayload.decode(buffer));
        }

        private static void handle(GradientStatePacket packet, Supplier<NetworkEvent.Context> contextSupplier) {
            NetworkEvent.Context context = contextSupplier.get();
            context.setPacketHandled(true);
            if (packet.payload != null) {
                context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> ClientTrailPaletteSync.acceptGradient(context.getNetworkManager(), packet.entityId,
                                packet.entityUuid, packet.payload.gradient())));
            }
        }
    }
}
