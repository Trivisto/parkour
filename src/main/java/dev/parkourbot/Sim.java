package dev.parkourbot;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;


/**
 * A copy of vanilla's player movement (LocalPlayer.aiStep -> LivingEntity.aiStep -> travelInAir -> Entity.move),
 * so we can try out a jump before doing it.
 */
public final class Sim {
	public static final class State {
		public double x, y, z, vx, vy, vz;
		public boolean onGround, sprinting;
		public boolean bumped;       // ran into the side of something last tick: the game stops the sprint for a tick

		public State copy() {
			State s = new State();
			s.x = x; s.y = y; s.z = z; s.vx = vx; s.vy = vy; s.vz = vz;
			s.onGround = onGround; s.sprinting = sprinting; s.bumped = bumped;
			return s;
		}

		public AABB box() {
			return new AABB(x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3);
		}
	}

	/** One tick of player input. forward: 1 = W, 0 = nothing, -1 = S. */
	public record Input(float yaw, int forward, int strafe, boolean sprint, boolean jump) {
		/** strafe: 1 = A (left), -1 = D (right). */
		public Input(float yaw, int forward, boolean sprint, boolean jump) {
			this(yaw, forward, 0, sprint, jump);
		}
	}

	/** Per-player constants read once per planning round. */
	public static final class Consts {
		double walkSpeed;   // movement speed attribute without the sprint bonus
		double jumpPower;
		double gravity;
		boolean slowFalling;
		boolean canSprint;  // vanilla refuses to sprint at 6 food or less (3 drumsticks)

		public static Consts of(LocalPlayer p) {
			Consts c = new Consts();
			c.canSprint = p.getFoodData().getFoodLevel() > 6 || p.getAbilities().mayfly;
			double speed = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
			c.walkSpeed = p.isSprinting() ? speed / 1.3 : speed;
			float boost = p.hasEffect(MobEffects.JUMP_BOOST) ? 0.1f * (p.getEffect(MobEffects.JUMP_BOOST).getAmplifier() + 1) : 0f;
			c.jumpPower = (float) p.getAttributeValue(Attributes.JUMP_STRENGTH) + boost;
			c.gravity = p.getAttributeValue(Attributes.GRAVITY);
			c.slowFalling = p.hasEffect(MobEffects.SLOW_FALLING);
			return c;
		}
	}

	public static State of(LocalPlayer p) {
		State s = new State();
		Vec3 pos = p.position(), v = p.getDeltaMovement();
		s.x = pos.x; s.y = pos.y; s.z = pos.z;
		s.vx = v.x; s.vy = v.y; s.vz = v.z;
		s.onGround = p.onGround();
		s.sprinting = p.isSprinting();
		s.bumped = p.horizontalCollision && !p.minorHorizontalCollision;
		return s;
	}

	public static void step(State s, Input in, Level level, Entity player, Consts c) {
		// LivingEntity.aiStep: tiny velocities snap to zero
		if (Math.abs(s.vx) < 0.003) s.vx = 0;
		if (Math.abs(s.vy) < 0.003) s.vy = 0;
		if (Math.abs(s.vz) < 0.003) s.vz = 0;

		// LocalPlayer sprint logic: needs forward input
		s.sprinting = in.sprint() && in.forward() > 0 && c.canSprint && !s.bumped;
		// LocalPlayer.modifyInput: scale by 0.98, then keep diagonal input inside the unit square
		float ix = in.strafe() * 0.98f, iz = in.forward() * 0.98f;
		float len = Mth.sqrt(ix * ix + iz * iz);
		float xxa = 0, zza = 0;
		if (len > 0) {
			float ux = ix / len, uz = iz / len;
			float ax = Math.abs(ux), az = Math.abs(uz);
			float r = az > ax ? ax / az : az / ax;
			float h = Math.min(len * Mth.sqrt(1 + r * r), 1f);
			xxa = ux * h;
			zza = uz * h;
		}

		// jumpFromGround
		if (in.jump() && s.onGround) {
			s.vy = Math.max(c.jumpPower, s.vy);
			if (s.sprinting) {
				float r = in.yaw() * 0.017453292f;
				s.vx += -Mth.sin(r) * 0.2f;
				s.vz += Mth.cos(r) * 0.2f;
			}
		}

		// travelInAir
		float friction = s.onGround ? frictionBelow(level, s) : 1.0f;
		float drag = friction * 0.91f;
		float speed = s.onGround
				? (float) (c.walkSpeed * (s.sprinting ? 1.3 : 1.0)) * (0.21600002f / (friction * friction * friction))
				: (s.sprinting ? 0.025999999f : 0.02f);
		double lsq = xxa * xxa + zza * zza;
		if (lsq >= 1.0E-7) {                     // Entity.getInputVector
			double vx = xxa, vz = zza;
			if (lsq > 1) { double l = Math.sqrt(lsq); vx /= l; vz /= l; }
			vx *= speed; vz *= speed;
			float sin = Mth.sin(in.yaw() * ((float) Math.PI / 180f));
			float cos = Mth.cos(in.yaw() * ((float) Math.PI / 180f));
			s.vx += vx * cos - vz * sin;
			s.vz += vz * cos + vx * sin;
		}

		// Entity.move: run the game's own collision code (block collisions AND step-up, which can cancel
		// a jump under an overhang) on our pretend position, then put the player back exactly as it was
		Vec3 want = new Vec3(s.vx, s.vy, s.vz);
		Vec3 got = collide(player, want, s);
		s.x += got.x; s.y += got.y; s.z += got.z;
		boolean hitX = !Mth.equal(want.x, got.x), hitZ = !Mth.equal(want.z, got.z);
		boolean hitY = want.y != got.y;
		s.bumped = (hitX || hitZ) && !minorHit(in.yaw(), xxa, zza, got);
		s.onGround = hitY && want.y < 0;
		if (hitX) s.vx = 0;
		if (hitZ) s.vz = 0;
		if (hitY) s.vy = 0;

		double g = c.gravity;
		if (c.slowFalling && s.vy <= 0) g = Math.min(g, 0.01);
		s.vy = (s.vy - g) * 0.98f;
		s.vx *= drag;
		s.vz *= drag;
	}

	/** Entity.isHorizontalCollisionMinor: only brushed along it (within 8 degrees of where we push), the sprint goes on. */
	private static boolean minorHit(float yaw, float xxa, float zza, Vec3 moved) {
		float r = yaw * 0.017453292f;
		double sin = Mth.sin(r), cos = Mth.cos(r);
		double x = xxa * cos - zza * sin, z = zza * cos + xxa * sin;
		double a = x * x + z * z, b = moved.x * moved.x + moved.z * moved.z;
		if (a < 1.0E-5f || b < 1.0E-5f) return false;
		return Math.acos((x * moved.x + z * moved.z) / Math.sqrt(a * b)) < 0.13962634f;
	}

	private static Vec3 collide(Entity player, Vec3 want, State s) {
		AABB box = player.getBoundingBox();
		boolean ground = player.onGround;
		try {
			player.setBoundingBox(s.box());
			player.onGround = s.onGround;
			return player.collide(want);
		} finally {
			player.setBoundingBox(box);
			player.onGround = ground;
		}
	}

	private static float frictionBelow(Level level, State s) {
		BlockPos below = BlockPos.containing(s.x, s.y - 0.5000001, s.z);
		return level.getBlockState(below).getBlock().getFriction();
	}
}
