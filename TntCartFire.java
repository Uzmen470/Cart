package com.example.tntcartfire;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.block.AbstractFireBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public class TntCartFire implements ModInitializer {
    // Nisanin bir yone kayma suresi (tick). 20 tick = 1 saniye.
    private static final int AIM_TICKS = 4;

    private final Map<UUID, Task> tasks = new HashMap<>();

    @Override
    public void onInitialize() {
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            // Sadece sunucu tarafinda calisir (tek oyunculu dahil)
            if (!(world instanceof ServerWorld serverWorld)
                    || !(player instanceof ServerPlayerEntity serverPlayer)
                    || player.isSpectator()
                    || !player.canModifyBlocks()
                    || tasks.containsKey(player.getUuid())) {
                return ActionResult.PASS;
            }

            // Raya TNT'li maden arabasi mi konuyor?
            BlockPos railPos = hit.getBlockPos();
            if (!player.getStackInHand(hand).isOf(Items.TNT_MINECART)
                    || !world.getBlockState(railPos).isIn(BlockTags.RAILS)
                    || findLighter(serverPlayer).isEmpty()) {
                return ActionResult.PASS;
            }

            // Rayin oyuncuya bakan yonundeki bir blok
            Direction toPlayer = Direction.getFacing(
                    player.getX() - (railPos.getX() + 0.5),
                    0.0,
                    player.getZ() - (railPos.getZ() + 0.5));
            BlockPos firePos = railPos.offset(toPlayer);

            if (canLight(serverWorld, serverPlayer, firePos, toPlayer)) {
                tasks.put(player.getUuid(),
                        new Task(serverWorld, serverPlayer, railPos, firePos, toPlayer));
            }

            // PASS: maden arabasi normal sekilde konmaya devam eder
            return ActionResult.PASS;
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> tasks.entrySet().removeIf(entry -> {
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(entry.getKey());
            Task task = entry.getValue();
            if (player == null || !player.isAlive() || player.getEntityWorld() != task.world) {
                return true;
            }
            return task.tick(player);
        }));
    }

    private static boolean canLight(ServerWorld world, ServerPlayerEntity player,
                                    BlockPos pos, Direction direction) {
        return world.getBlockState(pos).isAir()
                && world.canEntityModifyAt(player, pos)
                && AbstractFireBlock.canPlaceAt(world, pos, direction);
    }

    // Once sol el, sonra hizli erisim cubugu
    private static ItemStack findLighter(ServerPlayerEntity player) {
        if (player.getOffHandStack().isOf(Items.FLINT_AND_STEEL)) {
            return player.getOffHandStack();
        }
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getStack(slot);
            if (stack.isOf(Items.FLINT_AND_STEEL)) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    // Nisani atese kaydirir, atesi yakar, sonra arabaya geri dondurur
    private static final class Task {
        private final ServerWorld world;
        private final BlockPos firePos;
        private final Direction direction;
        private final float startYaw, startPitch, fireYaw, firePitch, cartYaw, cartPitch;
        private int age;

        Task(ServerWorld world, ServerPlayerEntity player, BlockPos railPos,
             BlockPos firePos, Direction direction) {
            this.world = world;
            this.firePos = firePos;
            this.direction = direction;
            this.startYaw = player.getYaw();
            this.startPitch = player.getPitch();

            Vec3d eye = player.getEyePos();
            // Atesin yanacagi zemin ve arabanin govdesi
            Vec3d fire = new Vec3d(firePos.getX() + 0.5, firePos.getY(), firePos.getZ() + 0.5);
            Vec3d cart = new Vec3d(railPos.getX() + 0.5, railPos.getY() + 0.35, railPos.getZ() + 0.5);
            this.fireYaw = yawTo(eye, fire);
            this.firePitch = pitchTo(eye, fire);
            this.cartYaw = yawTo(eye, cart);
            this.cartPitch = pitchTo(eye, cart);
        }

        // true donerse gorev bitmistir
        boolean tick(ServerPlayerEntity player) {
            age++;
            if (age <= AIM_TICKS) {
                look(player, startYaw, startPitch, fireYaw, firePitch, age);
                if (age == AIM_TICKS) {
                    light(player);
                }
                return false;
            }
            look(player, fireYaw, firePitch, cartYaw, cartPitch, age - AIM_TICKS);
            return age >= AIM_TICKS * 2;
        }

        private void light(ServerPlayerEntity player) {
            ItemStack lighter = findLighter(player);
            if (lighter.isEmpty() || !canLight(world, player, firePos, direction)) {
                return;
            }
            world.setBlockState(firePos, AbstractFireBlock.getState(world, firePos));
            world.playSound(null, firePos, SoundEvents.ITEM_FLINTANDSTEEL_USE,
                    SoundCategory.BLOCKS, 1.0f, 1.0f);
            lighter.damage(1, world, player, item -> {});
        }

        private static void look(ServerPlayerEntity player, float fromYaw, float fromPitch,
                                 float toYaw, float toPitch, int step) {
            float t = (float) step / AIM_TICKS;
            float eased = t * t * (3.0f - 2.0f * t);
            // wrapDegrees: en kisa yonden don
            float yaw = fromYaw + MathHelper.wrapDegrees(toYaw - fromYaw) * eased;
            float pitch = fromPitch + (toPitch - fromPitch) * eased;
            player.rotate(yaw, false, pitch, false);
        }

        private static float yawTo(Vec3d from, Vec3d to) {
            return (float) Math.toDegrees(Math.atan2(to.z - from.z, to.x - from.x)) - 90.0f;
        }

        private static float pitchTo(Vec3d from, Vec3d to) {
            double flat = Math.hypot(to.x - from.x, to.z - from.z);
            return (float) -Math.toDegrees(Math.atan2(to.y - from.y, flat));
        }
    }
}
