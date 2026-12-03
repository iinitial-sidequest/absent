package net.noah.absent.client.macro.nav;

/** One node of a route: the block the player's feet end up in, and the move that gets there. */
public record Step(int x, int y, int z, MoveType move) {}