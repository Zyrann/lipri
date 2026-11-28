package com.smartbuilder.mixin;

import com.smartbuilder.event.Ev;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.PacketCallbacks;
import net.minecraft.network.packet.BundlePacket;
import net.minecraft.network.packet.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lets SmartBuilder see the packets (Fabric API has no packet-level event). It only READS: nothing is ever cancelled or changed.
 *
 * <p>SEND: the head of {@code ClientConnection.send(Packet, PacketCallbacks)} (1.21.1 yarn: {@code send(Packet)} calls it with null callbacks, and it calls the
 * three-argument one), so every packet the client sends is seen once, before it goes out - the movement trace and the click acknowledgement bookkeeping
 * ({@code Acks}) use it.
 *
 * <p>RECEIVE: {@code channelRead0} just before it hands the packet to {@code handlePacket}, i.e. on the NETWORK thread, at the moment the packet ARRIVES - before
 * the game thread has applied it ({@code NetworkThreadUtils.forceMainThread} re-queues it). {@code Acks} counts "the server answered" from this moment on and waits
 * one more tick before it trusts the world, which is exactly what its atomics are for. A bundle ({@code BundleS2CPacket}) is looked into.
 */
@Mixin(ClientConnection.class)
public abstract class ClientConnectionMixin {
    @Inject(method = "send(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/PacketCallbacks;)V", at = @At("HEAD"))
    private void smartbuilder$sent(Packet<?> packet, PacketCallbacks callbacks, CallbackInfo ci) {
        Ev.packetSent(packet);
    }

    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/packet/Packet;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/network/ClientConnection;handlePacket(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;)V", shift = At.Shift.BEFORE))
    private void smartbuilder$received(ChannelHandlerContext context, Packet<?> packet, CallbackInfo ci) {
        if (packet instanceof BundlePacket<?> bundle) {
            for (Packet<?> inner : bundle.getPackets()) Ev.packetReceived(inner);
        } else {
            Ev.packetReceived(packet);
        }
    }
}
