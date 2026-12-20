package dev.parkourbot;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Walking pathfinder (A*) over normal ground: walk, step up slabs/stairs, jump up one block, drop down up to 3,
 * never through lava, fire, cactus, portals and the like, and it prefers to keep away from edges.
 * Positions are "feet cells": the block the player's feet are in when standing there.
 */
final class Nav {
	private Nav() {}

	static final int MAX_NODES = 40000;
	static final int RANGE = 72;      // won't search farther than this from the start

	private static final Set<Block> DANGER = Set.of(Blocks.FIRE, Blocks.SOUL_FIRE, Blocks.CACTUS, Blocks.SWEET_BERRY_BUSH,
			Blocks.POWDER_SNOW, Blocks.COBWEB, Blocks.WITHER_ROSE, Blocks.MAGMA_BLOCK, Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE,
			Blocks.NETHER_PORTAL, Blocks.END_PORTAL, Blocks.END_GATEWAY, Blocks.POINTED_DRIPSTONE, Blocks.LAVA, Blocks.LAVA_CAULDRON);

	static boolean danger(BlockState s) {
		return DANGER.contains(s.getBlock()) || s.getFluidState().is(FluidTags.LAVA);
	}

	/** Height the player stands at in this feet cell, or NaN if a player can't stand there safely. */
	static double standY(Level l, BlockPos f) {
		if (!l.hasChunkAt(f)) return Double.NaN;
		BlockState sf = l.getBlockState(f);
		if (danger(sf)) return Double.NaN;
		VoxelShape cf = sf.getCollisionShape(l, f);
		double y;
		if (cf.isEmpty()) {
			BlockPos b = f.below();
			BlockState sb = l.getBlockState(b);
			if (danger(sb)) return Double.NaN;
			VoxelShape cb = sb.getCollisionShape(l, b);
			if (cb.isEmpty()) {
				if (!sf.getFluidState().is(FluidTags.WATER)) return Double.NaN;  // air: nothing to stand on
				y = f.getY();                                                   // water: swim at this level
			} else {
				double top = cb.max(Direction.Axis.Y);
				if (top <= 0.5 || top > 1.0) return Double.NaN;  // slab below = that cell is the feet cell; fences/walls: no
				y = b.getY() + top;
			}
		} else {
			double top = cf.max(Direction.Axis.Y);
			if (top > 0.5) return Double.NaN;                    // a solid block is in the way
			y = f.getY() + top;                                  // carpet, slab, snow layer...
		}
		// room for the player (1.8 tall) above that
		for (BlockPos u = f.above(); u.getY() < y + 1.8; u = u.above()) {
			BlockState su = l.getBlockState(u);
			if (danger(su)) return Double.NaN;
			VoxelShape cu = su.getCollisionShape(l, u);
			if (!cu.isEmpty() && u.getY() + cu.min(Direction.Axis.Y) < y + 1.8) return Double.NaN;
		}
		return y;
	}

	static boolean trigger(BlockState s) {
		return s.getBlock() instanceof net.minecraft.world.level.block.BasePressurePlateBlock
				|| s.is(Blocks.TRIPWIRE);
	}

	static boolean water(Level l, BlockPos f) {
		return l.getBlockState(f).getFluidState().is(FluidTags.WATER);
	}

	private static boolean clear(Level l, BlockPos c) {
		BlockState s = l.getBlockState(c);
		return !danger(s) && s.getCollisionShape(l, c).isEmpty();
	}

	/** Next to a drop of more than 3 blocks (or the void)? Paths stay away from those when they can. */
	private static boolean nearDrop(Level l, BlockPos f) {
		for (Direction d : Direction.Plane.HORIZONTAL) {
			BlockPos m = f.relative(d);
			if (!clear(l, m)) continue;
			boolean deep = true;
			for (int k = 1; k <= 4 && deep; k++) deep = clear(l, m.below(k));
			if (deep) return true;
		}
		return false;
	}

	private static final class Node implements Comparable<Node> {
		final BlockPos pos;
		final double y;
		double g = Double.MAX_VALUE, f;
		Node parent;
		boolean closed;

		Node(BlockPos pos, double y) { this.pos = pos; this.y = y; }

		@Override
		public int compareTo(Node o) { return Double.compare(f, o.f); }
	}

	/** Where to start: the feet cell under the player, or a close one if that's on an edge. */
	static BlockPos startCell(Level l, double x, double y, double z) {
		BlockPos c = BlockPos.containing(x, y + 0.01, z);
		if (!Double.isNaN(standY(l, c))) return c;
		for (BlockPos o : new BlockPos[]{c.below(), c.above()}) if (!Double.isNaN(standY(l, o))) return o;
		BlockPos best = null;
		double bd = 1e9;
		for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++) {
			BlockPos o = c.offset(dx, dy, dz);
			if (Double.isNaN(standY(l, o))) continue;
			double d = Math.hypot(o.getX() + 0.5 - x, o.getZ() + 0.5 - z) + Math.abs(dy);
			if (d < bd) { bd = d; best = o; }
		}
		return best;
	}

	/** Cheapest walking path from start to any of the goals (feet cells), or null. */
	static List<BlockPos> path(Level l, BlockPos start, List<BlockPos> goals) {
		if (start == null || goals.isEmpty()) return null;
		double sy = standY(l, start);
		if (Double.isNaN(sy)) return null;
		Map<Long, Node> nodes = new HashMap<>();
		PriorityQueue<Node> open = new PriorityQueue<>();
		Node s = new Node(start, sy);
		s.g = 0;
		s.f = h(start, goals);
		nodes.put(start.asLong(), s);
		open.add(s);
		int expanded = 0;
		while (!open.isEmpty() && expanded < MAX_NODES) {
			Node a = open.poll();
			if (a.closed) continue;
			a.closed = true;
			expanded++;
			if (goals.contains(a.pos)) return unwind(a);
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					if (dx == 0 && dz == 0) continue;
					boolean diag = dx != 0 && dz != 0;
					for (int dy = 1; dy >= -3; dy--) {
						BlockPos n = a.pos.offset(dx, dy, dz);
						if (Math.abs(n.getX() - start.getX()) > RANGE || Math.abs(n.getZ() - start.getZ()) > RANGE) continue;
						double ny = standY(l, n);
						if (Double.isNaN(ny)) continue;
						double rise = ny - a.y;
						if (rise > 1.25) continue;
						if (!canMove(l, a, n, dx, dz, dy, rise, diag)) continue;
						double cost = diag ? 1.4142 : 1.0;
						if (rise > 0.6) cost += 1.0;                 // jump
						if (rise < -0.6) cost += 0.5 * -rise;        // drop
						if (water(l, n)) cost += 4;
						// other pressure plates / tripwires can start or trigger things: walk around them
						if (!goals.contains(n) && trigger(l.getBlockState(n))) cost += 30;
						if (nearDrop(l, n)) cost += 2.5;
						Node b = nodes.get(n.asLong());
						if (b == null) { b = new Node(n, ny); nodes.put(n.asLong(), b); }
						if (b.closed) continue;
						double g = a.g + cost;
						if (g < b.g) {
							b.g = g;
							b.f = g + h(n, goals);
							b.parent = a;
							open.add(b);
						}
					}
				}
			}
		}
		return null;
	}

	private static boolean canMove(Level l, Node a, BlockPos n, int dx, int dz, int dy, double rise, boolean diag) {
		BlockPos from = a.pos;
		if (rise > 0.6) {
			// jumping up: no diagonal jumps, and room above our head for the jump
			if (diag) return false;
			return clear(l, from.above(2));
		}
		if (dy < 0) {
			// dropping down: the column we fall through must be empty (feet and head heights)
			BlockPos col = from.offset(dx, 0, dz);
			for (int y = col.getY() + 1; y > n.getY(); y--) {
				if (!clear(l, new BlockPos(col.getX(), y, col.getZ()))) return false;
			}
			if (diag && (trigger(l.getBlockState(from.offset(dx, 0, 0))) || trigger(l.getBlockState(from.offset(0, 0, dz)))
					|| !clear(l, from.offset(dx, 0, 0)) || !clear(l, from.offset(0, 0, dz))
					|| !clear(l, from.offset(dx, 1, 0)) || !clear(l, from.offset(0, 1, dz)))) return false;
			return true;
		}
		if (diag) {
			// don't cut corners: both side cells must be open at body height
			for (BlockPos side : new BlockPos[]{from.offset(dx, Math.max(0, dy), 0), from.offset(0, Math.max(0, dy), dz)}) {
				if (!clear(l, side.above()) ) return false;
				BlockState ss = l.getBlockState(side);
				VoxelShape cs = ss.getCollisionShape(l, side);
				if (danger(ss) || trigger(ss) || (!cs.isEmpty() && cs.max(Direction.Axis.Y) > 0.5)) return false;
			}
		}
		return true;
	}

	private static double h(BlockPos p, List<BlockPos> goals) {
		double best = 1e9;
		for (BlockPos g : goals) best = Math.min(best, Math.hypot(g.getX() - p.getX(), g.getZ() - p.getZ()));
		return best;
	}

	private static List<BlockPos> unwind(Node n) {
		List<BlockPos> out = new ArrayList<>();
		for (Node k = n; k != null; k = k.parent) out.add(k.pos);
		Collections.reverse(out);
		return out;
	}
}
