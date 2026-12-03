package net.noah.absent.client.macro.nav;

/** The kinds of step the pathfinder can plan (the same set Baritone uses, minus pillaring and bridging). */
public enum MoveType {
    /** One block forward on the same level. */
    TRAVERSE,
    /** One block diagonally on the same level. */
    DIAGONAL,
    /** One block forward and one block up (a jump). */
    ASCEND,
    /** One block forward and then a drop of 1 to 3 blocks. */
    DESCEND,
    /** A sprint-jump across a gap of 1 or 2 blocks. */
    PARKOUR
}