package voidsong.naturalphilosophy.common.worldgen.features;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;
import voidsong.naturalphilosophy.common.blocks.interfaces.GrowingPlantBlockExtension;
import voidsong.naturalphilosophy.common.worldgen.features.CliffsFeature.CliffsConfiguration;

public class CliffsFeature extends Feature<CliffsConfiguration> {
    public CliffsFeature(Codec<CliffsConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<CliffsConfiguration> context) {
        CliffsConfiguration config = context.config();
        WorldGenLevel level = context.level();
        BlockPos origin = context.origin();

        // Pre-process to mark one to two block thick overhangs without any other overhangs within a 3x3 area centered on them
        // These mess up detection by being processed as overhangs to be avoided placement for & overhangs to not place by
        byte[][] overhangDepth = new byte[18][18];
        MutableBlockPos mut = origin.mutable();
        for (int i = -1; i < 17; i++)
            for (int j = -1; j < 17; j++) {
                int centerHeight = getHeight(level, mut.setWithOffset(origin, i, 0, j));
                mut.setWithOffset(origin, i, 0, j).setY(centerHeight);
                for (byte k = 0; k < 6; k++) {
                    mut.move(Direction.DOWN);
                    if (level.getBlockState(mut).canBeReplaced()) {
                        overhangDepth[i + 1][j + 1] = k;
                        break;
                    }
                }
            }
        // Remove all the marked overhangs by replacing them with air blocks
        for (int i = 0; i < 16; i++)
            for (int j = 0; j < 16; j++)
                if (overhangDepth[i+1][j+1] < 3 && overhangDepth[i+1][j+1] > 0) {
                    boolean neighbors = false;
                    for (int k = -1; k < 2 && !neighbors; k++)
                        for (int l = -1; l < 2; l++) {
                            if (overhangDepth[i + 1 + k][j + 1 + l] != 0 && !(k == 0 && l == 0)) {
                                neighbors = true;
                                break;
                            }
                        }
                    if (!neighbors) {
                        int centerHeight = getHeight(level, mut.setWithOffset(origin, i, 0, j));
                        level.setBlock(mut.setWithOffset(origin, i, 0, j).setY(centerHeight - 1), Blocks.AIR.defaultBlockState(), 2);
                        if (overhangDepth[i+1][j+1] == 2) level.setBlock(mut.below(), Blocks.AIR.defaultBlockState(), 2);
                        overhangDepth[i+1][j+1] = 0;
                    }
                }

        // Data storage for cliff & cliff-edge processing
        boolean[][] cliffPlacement = new boolean[18][18];
        boolean[][] cliffAmendmentPlacement = new boolean[18][18];
        boolean[][] cliffUpslopeAmendment = new boolean[18][18];
        boolean[][] cliffPaneAmendment = new boolean[18][18];
        boolean[][] cliffPaneAmendmentShort = new boolean[18][18];
        boolean[][] cliffPaneAmendmentTall = new boolean[18][18];
        boolean[][] caveLipEdge = new boolean[18][18];
        boolean[][][] overhangDiscontinuityDirections = new boolean[18][18][4];

        // Fill the placement arrays with their values so they can be processed
        for (int i = -1; i < 17; i++) {
            for (int j = -1; j < 17; j++) {
                // Get heightmap heights for the five blocks in a + pattern we care about for slope
                int centerHeight = getHeight(level, mut.setWithOffset(origin, i, 0, j));
                int northHeight = getHeight(level, mut.setWithOffset(origin, i, 0, j - 1));
                int eastHeight  = getHeight(level, mut.setWithOffset(origin, i + 1, 0, j));
                int southHeight = getHeight(level, mut.setWithOffset(origin, i, 0, j + 1));
                int westHeight  = getHeight(level, mut.setWithOffset(origin, i - 1, 0, j));
                // Get actual block position of this coordinate
                int blockY = centerHeight - 1;
                // Get adjacent heightmap min & max heights. We include this block in max but not min to keep spires but not pits as stone
                int min = Math.min(northHeight, Math.min(eastHeight, Math.min(southHeight, westHeight)));
                int maxAdjacent = Math.max(northHeight, Math.max(eastHeight, Math.max(southHeight, westHeight)));
                int max = Math.max(centerHeight, maxAdjacent);
                // Check if we're on a cliff lip (low depth, flat height profile) based on the top of this block column if run at the surface
                if (overhangDepth[i+1][j+1] > 0 && overhangDepth[i+1][j+1] < 4 && (max - blockY < 3)) continue;
                // Add to the potential amendment placement area if we are just on the border
                if ((max - min) == 2 && !(max > maxAdjacent)) cliffAmendmentPlacement[i + 1][j + 1] = true;
                if (centerHeight - min == 2 && centerHeight == max) cliffUpslopeAmendment[i + 1][j + 1] = true;
                if (max - min == 3) cliffPaneAmendment[i + 1][j + 1] = true;
                if ((Math.abs(northHeight - southHeight) == 4 || Math.abs(eastHeight - westHeight) == 4) && maxAdjacent - centerHeight == 2 && config.test) cliffPaneAmendmentTall[i + 1][j + 1] = true;
                if (max - min == 3 && centerHeight - min == 1) cliffPaneAmendmentShort[i + 1][j + 1] = true;
                // Use the height difference we need to check to ensure this is a cliff (max - min >= 3) or a one-block spire (max > maxAdjacent)
                if ((max - min) < 3 && !(max > maxAdjacent && (max - min) == 2)) continue;
                // Process cliff overhang checks for this column
                // Set offset height
                mut.setWithOffset(origin, i, 0, j).setY(blockY + 2);
                boolean caveLipFloor = false;
                boolean unlippedCliff = false;
                // Check that we're not at the bottom of a hanging-over cave entrance by checking if there's air pockets beneath ground height on the sides
                for (Direction offset : Direction.Plane.HORIZONTAL) {
                    // Get the surface height to determine if this direction has potential to be an overhang
                    int surfaceHeight = switch (offset) {
                        case NORTH -> northHeight;
                        case EAST -> eastHeight;
                        case SOUTH -> southHeight;
                        case WEST -> westHeight;
                        default -> Integer.MIN_VALUE;
                    };
                    // If this direction has potential to be an overhang for this column, determine whether it is or not
                    if (surfaceHeight > centerHeight + 1) {
                        boolean gappedColumn = false;
                        // Get whether the column to the side is gapped; check overhang depth first then replaceability
                        // Should cut down on expensive world queries while not disrupting position setting
                        // Only checks overhang array when we are within bounds for it
                        if (i + offset.getStepX() > -2 && i + offset.getStepX() < 17 && j + offset.getStepZ() > -2 && j + offset.getStepZ() < 17) {
                            int offsetOverhang = overhangDepth[i + 1 + offset.getStepX()][j + 1 + offset.getStepZ()];
                            gappedColumn = offsetOverhang < (surfaceHeight - centerHeight) && offsetOverhang > 0;
                        }
                        if (!gappedColumn) {
                            // Get the replaceability of the block to any side, then reset the mutable pos
                            mut.move(offset);
                            gappedColumn = level.getBlockState(mut).canBeReplaced();
                            // We need to always analyze the bottom block to ensure we don't desync from the true position
                            gappedColumn = level.getBlockState(mut.move(Direction.DOWN)).canBeReplaced() || gappedColumn;
                            mut.move(offset.getOpposite()).move(Direction.UP);
                        }
                        // Check the height to see if there is a gapped column below heightmap
                        if (gappedColumn) {
                            overhangDiscontinuityDirections[i + 1][j + 1][offset.get2DDataValue()] = true;
                            caveLipFloor = true;
                        }
                        // Unlipped cliff should also require this to be grass or otherwise a replaceable block
                        if (!gappedColumn && (surfaceHeight - centerHeight) > 2)
                            unlippedCliff = true;
                    // This check passes for a depth change for the column of at least 2, as well as if the columns are not discontinuous across that direction
                    // Discontinuity is determined if the overhang depth of the center column is greater than or equal to the height change across the columns
                    } else if (centerHeight > surfaceHeight + 1) {
                        if (overhangDepth[i + 1][j + 1] == 0 || ((centerHeight - surfaceHeight) <= overhangDepth[i + 1][j + 1])) unlippedCliff = true;
                    }
                }
                // Update the cave lip edge array, reset overhang discontinuity array, and continue
                if (caveLipFloor && !unlippedCliff) {
                    caveLipEdge[i + 1][j + 1] = true;
                    overhangDiscontinuityDirections[i + 1][j + 1] = new boolean[]{false, false, false, false};
                    continue;
                }
                // Check if we're at the bottom of the edge of a shallow cave (stone bottom, smaller than 5 block drop)
                // We filter this to within the current chunk to not filter out already-placed cliffs from other chunks
                if ((i >= 0 && i <= 15 && j >= 0 && j <= 15) && (maxAdjacent - centerHeight) < 5) {
                    if (config.passthrough.test(level, mut.setWithOffset(origin, i, 0, j).setY(blockY))) continue;
                }
                // Update the cliff array for later processing
                cliffPlacement[i + 1][j + 1] = true;
            }
        }

        // Pre-process to copy overhang discontinuities across to their opposite pairings
        // This is a secondary post-assignment iteration to not require removal of copies for non-cliff columns' neighbors
        for (int i = 0; i < 18; i++)
            for (int j = 0; j < 18; j++)
                for (Direction offset : Direction.Plane.HORIZONTAL) {
                    int xStep = i + offset.getStepX();
                    int zStep = j + offset.getStepZ();
                    if (overhangDiscontinuityDirections[i][j][offset.get2DDataValue()] && xStep > -1 && xStep < 18 && zStep > -1 && zStep < 18) {
                        overhangDiscontinuityDirections[xStep][zStep][offset.getOpposite().get2DDataValue()] = true;
                    }
                }

        // Process the placement arrays
        // We iterate once per check rather than once overall to ensure one pass is finished before the next
        //
        // Remove any cliff areas that are single columns with either no cliffs surrounding them, OR a significant drop with few nearby columns
        // The second set are functionally equivalent to single columns with no communicating cliffs nearby
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++) {
                if (cliffPlacement[i][j]) {
                    // Set up search variables
                    int centerHeight = getHeight(level, mut.setWithOffset(origin, i-1, 0, j-1));
                    int surroundings = 0;
                    int maxHeightDiff = Integer.MIN_VALUE;
                    int squareSurroundings = 0;
                    boolean equalHeightColumns = false;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent columns & get the max height difference
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Surroundings does not increment for discontinuous contact across cliff overhangs even if cliff placement is present
                        if (cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] && !overhangDiscontinuityDirections[i][j][offset.get2DDataValue()]) {
                            surroundings++;
                            maxHeightDiff = Math.max(maxHeightDiff, centerHeight - getHeight(level, mut.move(offset)));
                            mut.move(offset.getOpposite());
                        }
                    }
                    // If there is a single directly adjacent column with "a significant drop", determine if it has "few nearby columns" and whether they are equal in height to the central column
                    if (surroundings == 1 && maxHeightDiff > 2) {
                        for (int k = -1; k < 2; k++)
                            for (int l = -1; l < 2; l++)
                                if (cliffPlacement[i+k][j+l] && !(k == 0 && l == 0)) {
                                    if(centerHeight == getHeight(level, mut.setWithOffset(origin, i-1+k, 0, j-1+l))) equalHeightColumns = true;
                                    squareSurroundings++;
                                }
                    }
                    // If we have zero surroundings or a significant drop with few nearby columns without any equal in height to the central column, remove it from the placement array
                    if (surroundings == 0 || (squareSurroundings > 0 && squareSurroundings < 3 && !equalHeightColumns)) cliffPlacement[i][j] = false;
                }
            }
        // Fill in any potential cliff areas that are two blocks tall and surrounded by three or more cliff blocks
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (cliffAmendmentPlacement[i][j]) {
                    int surroundings = 0;
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        surroundings += cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] ? 1 : 0;
                    }
                    if (surroundings > 2) cliffPlacement[i][j] = true;
                }
        // Fill in any potential columns where a single block of overhang is otherwise in the middle of a contiguous cliff
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (overhangDepth[i][j] > 0 && !cliffPlacement[i][j]) {
                    int drops = 0;
                    int cliffs = 0;
                    int centerHeight = getHeight(level, mut.setWithOffset(origin, i-1, 0, j-1));
                    Direction crossHookDrop = null;
                    Direction opposite;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent cliff column and drop columns
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        int offsetHeight = getHeight(level, mut.setWithOffset(origin, i-1 + offset.getStepX(), 0, j-1 + offset.getStepZ()));
                        // Increment the number of discontinuous overhang drops and cliff columns opposite them adjacent to this block
                        if (centerHeight > offsetHeight + Math.max(overhangDepth[i][j], 0)) {
                            // Increment drops
                            drops++;
                            // Increment any opposing cliff columns provided they are also not discontinuous
                            opposite = offset.getOpposite();
                            if (cliffPlacement[i + opposite.getStepX()][j + opposite.getStepZ()] && !overhangDiscontinuityDirections[i][j][opposite.get2DDataValue()]) {
                                crossHookDrop = offset;
                            }
                        }
                        // Increment the number of adjacent cliff blocks that are not discontinuous
                        else if (cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] && !overhangDiscontinuityDirections[i][j][offset.get2DDataValue()]) cliffs++;
                    }
                    // Fill in four cliffs or drops columns
                    if (drops > 0 && cliffs + drops == 4) cliffPlacement[i][j] = true;
                    // Check and fill in J-hook columns, ones where one cliff column is adjacent, and the other is offset back one block
                    if (drops == 2 && cliffs == 1 && crossHookDrop != null) {
                        // Coordinate offsets for the cross hook drop direction
                        int xOffset = crossHookDrop.getStepX();
                        int zOffset = crossHookDrop.getStepZ();
                        // Clockwise and counterclockwise directions from the adjacent drop column, to prevent repeated calls to rotate directions
                        Direction cw = crossHookDrop.getClockWise();
                        Direction ccw = crossHookDrop.getCounterClockWise();
                        // Check whether there is a J hooked column on the drop edge in the clockwise offset from the drop that is higher than the drop
                        int cwOffsetHeight = getHeight(level, mut.setWithOffset(origin, i-1 + xOffset + cw.getStepX(), 0, j-1 + zOffset + cw.getStepZ()));
                        boolean clockwise = cliffPlacement[i + xOffset + cw.getStepX()][j + zOffset + cw.getStepZ()] && !(cwOffsetHeight < centerHeight - overhangDepth[i][j]);
                        // Check whether there is a J hooked column on the drop edge in the counterclockwise offset from the drop that is higher than the drop
                        int ccwOffsetHeight = getHeight(level, mut.setWithOffset(origin, i-1 + xOffset + ccw.getStepX(), 0, j-1 + zOffset + ccw.getStepZ()));
                        boolean counterclockwise = cliffPlacement[i + xOffset + ccw.getStepX()][j + zOffset + ccw.getStepZ()] && !(ccwOffsetHeight < centerHeight - overhangDepth[i][j]);
                        // Place the cliff column for the central overhang column
                        if (clockwise || counterclockwise) cliffPlacement[i][j] = true;
                        // Place cliff column in the direction of the cliff hook behind it, to ensure there is not dirt visible behind the stone column
                        if (clockwise) cliffPlacement[i + cw.getStepX()][j + cw.getStepZ()] = true;
                        else if (counterclockwise) cliffPlacement[i + ccw.getStepX()][j + ccw.getStepZ()] = true;
                    }
                }
        // Remove long, single-column thick "panes" of cliff columns with no two-block drops that form along the bottom of short, sharp drops of three blocks
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (cliffPaneAmendmentShort[i][j]) {
                    int surroundings = 0;
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        surroundings += cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] && !cliffPaneAmendmentShort[i + offset.getStepX()][j + offset.getStepZ()] ? 1 : 0;
                    }
                    if (surroundings < 2) {
                        cliffPlacement[i][j] = false;
                    }
                }
        // Remove long, single-column thick "panes" of cliff columns with four block (2 + 2) drops that have no contiguous panes up- or down- slope
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (cliffPaneAmendmentTall[i][j]) {
                    boolean pane = false;
                    // The pane-detection checks for one or two parallel offset single-width pane columns that are tall, then checks to make sure there's no cliff columns of any type in the perpendicular direction
                    if ((cliffPaneAmendmentTall[i-1][j]) && (cliffPaneAmendmentTall[i+1][j]) && !(cliffPlacement[i][j-1] || cliffPlacement[i][j+1])) pane = true;
                    else if ((cliffPaneAmendmentTall[i][j-1]) && (cliffPaneAmendmentTall[i][j+1]) && !(cliffPlacement[i-1][j] || cliffPlacement[i+1][j])) pane = true;
                    // If the above two conditions are satisfied (one single-column thick pane of cliffs) we remove this column from placement
                    if (pane) cliffPlacement[i][j] = false;
                }
        // Remove long, single-column thick "panes" of cliff columns with three block (1 + 2) drops that have no contiguous panes up- or down- slope
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (cliffPaneAmendment[i][j] && !cliffPaneAmendmentShort[i][j]) {
                    boolean pane = false;
                    // The pane-detection checks for one or two parallel offset single-width pane columns that are not short, then checks to make sure there's no cliff columns of any type in the perpendicular direction
                    if ((cliffPaneAmendment[i-1][j] && !cliffPaneAmendmentShort[i-1][j]) && (cliffPaneAmendment[i+1][j] && !cliffPaneAmendmentShort[i+1][j]) && !(cliffPlacement[i][j-1] || cliffPlacement[i][j+1])) pane = true;
                    else if ((cliffPaneAmendment[i][j-1] && !cliffPaneAmendmentShort[i][j-1]) && (cliffPaneAmendment[i][j+1] && !cliffPaneAmendmentShort[i][j+1]) && !(cliffPlacement[i-1][j] || cliffPlacement[i+1][j])) pane = true;
                    // If the above two conditions are satisfied (one single-column thick pane of cliffs) we remove this column from placement
                    if (pane) cliffPlacement[i][j] = false;
                }
        // Remove any cliff areas that are two adjacent columns with no cliffs surrounding them or isolated adjacent triple columns
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++) {
                if (cliffPlacement[i][j]) {
                    int surroundings = 0;
                    int surroundingsWithRelativeSurroundings = 0;
                    Direction second = null;
                    // Search the directly adjacent columns (plus shape) to determine the count of first- and second- order connected columns
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Increment count of first-order contiguous columns, and proceed to check second-order contiguous columns
                        if (cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] && !overhangDiscontinuityDirections[i][j][offset.get2DDataValue()]) {
                            surroundings++;
                            boolean surroundingsRelative = false;
                            // Count second-order contiguous columns with bounds checks (arrayGetOrDefault) that return true if we cannot get cliff placement due to it being two blocks outside the chunk
                            for (Direction offsetRelative : Direction.Plane.HORIZONTAL) {
                                // This calculation should be disregarded if offset is back towards the origin point or the column is discontinuous across an overhang
                                boolean disregard = offsetRelative.equals(offset.getOpposite()) || overhangDiscontinuityDirections[i + offset.getStepX()][j + offset.getStepZ()][offsetRelative.get2DDataValue()];
                                // Surroundings only updates if the location shouldn't be disregarded due to any of the above the factors
                                surroundingsRelative = surroundingsRelative || (!disregard && arrayGetOrDefault(cliffPlacement, i, j, offset, offsetRelative, true));
                            }
                            if (surroundingsRelative) surroundingsWithRelativeSurroundings++;
                            else second = offset;
                        }
                    }
                    // Remove cliff placement if there are zero neighboring columns; this catches previous removals if they did not process fully
                    if (surroundings == 0) cliffPlacement[i][j] = false;
                    // Remove cliff placement if there is only one neighboring truly contiguous column (disregarding discontinuities across overhangs, etc)
                    if (surroundings == 1 && second != null) {
                        cliffPlacement[i][j] = false;
                        cliffPlacement[i + second.getStepX()][j + second.getStepZ()] = false;
                    }
                    if (surroundings == 2 && surroundingsWithRelativeSurroundings == 0) {
                        cliffPlacement[i][j] = false;
                        for (Direction offset : Direction.Plane.HORIZONTAL) {
                            if (!overhangDiscontinuityDirections[i][j][offset.get2DDataValue()]) cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] = false;
                        }
                    }
                }
            }
        // Re-add any removed cliff amendment columns that are between two cliff columns after the above removals
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if ((cliffPaneAmendment[i][j] || cliffPaneAmendmentTall[i][j]) && !cliffPlacement[i][j]) {
                    int surroundings = 0;
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        surroundings += cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] ? 1 : 0;
                    }
                    if (surroundings > (cliffPaneAmendmentShort[i][j] ? 2 : 1)) cliffPlacement[i][j] = true;
                }
        // Add in any two or more column length top-of-cliff not-quite-cliff (2 block difference) panes bookended by at least one cliff block perpendicular to the direction of travel
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (cliffUpslopeAmendment[i][j] && !cliffPlacement[i][j]) {
                    // Set up search variables
                    int surroundings = 0;
                    int height = getHeight(level, mut.setWithOffset(origin, i-1, 0, j-1));
                    Direction move = null;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent columns & get the max height difference
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Surroundings does not increment for discontinuous contact across cliff overhangs even if cliff placement is present
                        if (cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] && !overhangDiscontinuityDirections[i][j][offset.get2DDataValue()]) {
                            surroundings++;
                            if (height -2 < getHeight(level, mut.setWithOffset(origin, i-1+offset.getStepX(), 0, j-1+offset.getStepZ()))) move = offset.getOpposite();
                        }
                    }
                    // If the origin column has two or more adjacent columns and the direction of travel has been specified, we check to place the amendment pane
                    if (surroundings >= 2 && move != null) {
                        // Set up search variables
                        int count = 1;
                        int xOffset = i + move.getStepX();
                        int zOffset = j + move.getStepZ();
                        boolean lastValid = true;
                        // While we are not outside the chunk, and we have amendment columns to continue into, continue searching
                        while (xOffset > 0 && xOffset < 18 && zOffset > 0 && zOffset < 18 && cliffUpslopeAmendment[xOffset][zOffset] && !cliffPlacement[xOffset][zOffset] && lastValid) {
                            boolean sides = cliffPlacement[xOffset + move.getClockWise().getStepX()][zOffset + move.getClockWise().getStepZ()] || cliffPlacement[xOffset + move.getCounterClockWise().getStepX()][zOffset + move.getCounterClockWise().getStepZ()];
                            boolean equalHeight = getHeight(level, mut.setWithOffset(origin, xOffset-1, 0, zOffset-1)) == height;
                            // If we have at least one perpendicular cliff column and the next amendment is at equal height to the pane, continue and mark this column as cliff
                            if (sides && equalHeight) {
                                count++;
                                cliffPlacement[xOffset][zOffset] = true;
                                // Otherwise, we exit early by telling the while loop that the last column was invalid
                            } else {
                                lastValid = false;
                            }
                            // Update offsets last to ensure we have continuity through the entire loop body
                            xOffset = xOffset + move.getStepX();
                            zOffset = zOffset + move.getStepZ();
                        }
                        // If we placed one or more columns that are not the origin column, mark the origin column as a cliff as well
                        if (count > 1) cliffPlacement[i][j] = true;
                    }
                }
        // Remove any cliff areas that are two or three adjacent pane-amendment columns with no cliffs surrounding them, discounting other columns that cross chunk boundaries
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++) {
                if (cliffPaneAmendment[i][j] && (i == 1 || i == 16 || j == 1 || j == 16)) {
                    int surroundings = 0;
                    int surroundingsAmendment = 0;
                    Direction second = null;
                    boolean crossesChunkBoundary = false;
                    boolean secondOrderColumns = false;
                    // Search the directly adjacent columns (plus shape) to determine the count of first- and second- order connected columns
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Increment count of first-order contiguous columns, and proceed to check second-order contiguous columns
                        if (cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] && !overhangDiscontinuityDirections[i][j][offset.get2DDataValue()]) {
                            surroundings++;
                            if (i + offset.getStepX() == 0 || i + offset.getStepX() == 17 || j + offset.getStepZ() == 0 || j + offset.getStepZ() == 17) crossesChunkBoundary = true;
                            else {
                                // Count second-order contiguous columns with bounds checks (arrayGetOrDefault) that return true if we cannot get cliff placement due to it being two blocks outside the chunk
                                for (Direction offsetRelative : Direction.Plane.HORIZONTAL) {
                                    if (!offsetRelative.equals(offset.getOpposite()) && cliffPlacement[i + offset.getStepX() + offsetRelative.getStepX()][j + offset.getStepZ() + offsetRelative.getStepZ()]) secondOrderColumns = true;
                                }
                            }
                            boolean amendment = cliffPaneAmendment[i + offset.getStepX()][j + offset.getStepZ()] && !overhangDiscontinuityDirections[i][j][offset.get2DDataValue()];
                            if (amendment) {
                                second = offset;
                                if (cliffPaneAmendmentShort[i][j]) surroundingsAmendment++;
                            }
                        }
                    }
                    // Remove cliff placement if there are zero neighboring columns; this catches previous removals if they did not process fully
                    if (surroundings == 0) cliffPlacement[i][j] = false;
                    // Remove cliff placement if there is only one neighboring truly contiguous column (disregarding discontinuities across overhangs, etc)
                    if (surroundings == 1 && second != null && crossesChunkBoundary) {
                        cliffPlacement[i][j] = false;
                        cliffPlacement[i + second.getStepX()][j + second.getStepZ()] = false;
                    }
                    if (surroundings == 2 && surroundingsAmendment == 2 && crossesChunkBoundary && !secondOrderColumns) {
                        cliffPlacement[i][j] = false;
                        for (Direction offset : Direction.Plane.HORIZONTAL) {
                            if (!overhangDiscontinuityDirections[i][j][offset.get2DDataValue()]) cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] = false;
                        }
                    }
                }
            }
        // Removes singular columns protruding above cliff faces that are placed inverse normal (upslope) of the cliff face
        // These occur in single columns where one column satisfies the cliff height (>= 3 block change) but the rest of its "block pane" does not
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (cliffPlacement[i][j]) {
                    // Set up search variables
                    int centerHeight = getHeight(level, mut.setWithOffset(origin, i-1, 0, j-1));
                    int surroundings = 0;
                    int maxHeightDiff = Integer.MIN_VALUE;
                    int squareSurroundings = 0;
                    boolean equalHeightColumns = false;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent columns & get the max height difference
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Surroundings does not increment for discontinuous contact across cliff overhangs even if cliff placement is present
                        if (cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] && !overhangDiscontinuityDirections[i][j][offset.get2DDataValue()]) {
                            surroundings++;
                            maxHeightDiff = Math.max(maxHeightDiff, centerHeight - getHeight(level, mut.move(offset)));
                            mut.move(offset.getOpposite());
                        }
                    }
                    // If there is a single directly adjacent column within a pane of otherwise non-cliff columns (occurs at drop height of 2, this columns will have a height of 1 above that for 3)
                    // Determine the number of nearby columns and whether they are equal in height to the central column
                    if (surroundings == 1 && maxHeightDiff ==  2) {
                        for (int k = -1; k < 2; k++)
                            for (int l = -1; l < 2; l++)
                                if (cliffPlacement[i+k][j+l] && !(k == 0 && l == 0)) {
                                    if(centerHeight == getHeight(level, mut.setWithOffset(origin, i-1+k, 0, j-1+l))) equalHeightColumns = true;
                                    squareSurroundings++;
                                }
                    }
                    // If the above criterion are satisfied (nearby columns count was incremented, none equal in height to the central column), remove this column from the placement array
                    if (squareSurroundings > 0 && squareSurroundings < 4 && !equalHeightColumns) cliffPlacement[i][j] = false;
                }
        // Remove groups of quad columns in a 2x2 arrangement with no external attachments
        for (int i = 1; i < 16; i++)
            for (int j = 1; j < 16; j++)
                if (cliffPlacement[i][j] && cliffPlacement[i+1][j] && cliffPlacement[i][j+1] && cliffPlacement[i+1][j+1]) {
                    int count = 0;
                    int countOutsideChunk = 0;
                    int countShortOutsideChunk = 0;
                    for (int k = -1; k < 3; k++)
                        for (int l = -1; l < 3; l++) {
                            if (cliffPlacement[i + k][j + l]) {
                                count++;
                                if (i + k == 0 || i + k == 17 || j + l == 0 || j + l == 17) {
                                    countOutsideChunk++;
                                    if (cliffPaneAmendment[i + k][j + l]) countShortOutsideChunk++;
                                }
                            }
                        }
                    if (count == (countOutsideChunk < 2 && countShortOutsideChunk > 0 ? countOutsideChunk : 0) + 4) {
                        cliffPlacement[i][j] = false;
                        cliffPlacement[i+1][j] = false;
                        cliffPlacement[i][j+1] = false;
                        cliffPlacement[i+1][j+1] = false;
                    }
                }


        // Actually place the subset of the placement arrays that fits within the chunk
        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) {
                if (cliffPlacement[i+1][j+1]) {
                    int centerHeight = getHeight(level, mut.setWithOffset(origin, i, 0, j));
                    // Place the cliff block if we don't need to passthrough it. Default passthrough is for all ores, stones, terracotta, etc.
                    mut.setWithOffset(origin, i, 0, j ).setY(centerHeight);
                    boolean place;
                    // We only iterate up to a max of 16 blocks down as blocks that need amendment should not place below that
                    while ((place = config.replaceable.test(level, mut.move(Direction.DOWN))) || config.passthrough.test(level, mut) && (centerHeight - mut.getY() < 16)) {
                        if (place) level.setBlock(mut, config.provider.getState(context.random(), mut), 2);
                    }
                    if (level.getBlockState(mut).canBeReplaced() && ((config.replaceable.test(level, mut.below())) || config.passthrough.test(level, mut.below()))) {
                        while ((place = config.replaceable.test(level, mut.move(Direction.DOWN))) || config.passthrough.test(level, mut) && (centerHeight - mut.getY() < 16)) {
                            if (place) level.setBlock(mut, config.provider.getState(context.random(), mut), 2);
                        }
                    }
                    // Remove any grass or other plants that can't survive above the cliff; amend kelp
                    mut.setWithOffset(origin, i, 0, j ).setY(centerHeight);
                    BlockState relative = level.getBlockState(mut);
                    if (!relative.canSurvive(level, mut)) {
                        if (relative.getBlock() instanceof GrowingPlantBlockExtension extension && extension.naturalphilosophy$hasRootsBlock())
                            level.setBlock(mut, extension.naturalphilosophy$getRootsBlock().defaultBlockState(), 3);
                        else {
                            level.setBlock(mut, relative.hasProperty(BlockStateProperties.WATERLOGGED) && relative.getValue(BlockStateProperties.WATERLOGGED) ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
                            relative = level.getBlockState(mut.move(Direction.UP));
                            if (!relative.canSurvive(level, mut))
                                level.setBlock(mut, relative.hasProperty(BlockStateProperties.WATERLOGGED) && relative.getValue(BlockStateProperties.WATERLOGGED) ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
                        }
                    }
                }
            }
        }

        return true;
    }

    /**
     * Gets the "true" height of the top of terrain for a column
     * Takes the lowest of OCEAN_FLOOR and OCEAN_FLOOR_WG to allow for filtering to work as well as get underneath trees
     */
    private static int getHeight(LevelReader level, BlockPos pos) {
        return Math.min(level.getHeightmapPos(Heightmap.Types.OCEAN_FLOOR_WG, pos).getY(), level.getHeightmapPos(Heightmap.Types.OCEAN_FLOOR, pos).getY());
    }

    /**
     * Gets placement from the provided (18x18) array, or returns true if out of range
     */
    private static boolean arrayGetOrDefault(boolean[][] placement, int i, int j, Direction offset1, Direction offset2, boolean defaultValue) {
        int indexX = i + offset1.getStepX() + offset2.getStepX();
        int indexZ = j + offset1.getStepZ() + offset2.getStepZ();
        if (indexX < 0 || indexX > 17 || indexZ < 0 || indexZ > 17) {
            return defaultValue;
        } else {
            return placement[indexX][indexZ];
        }
    }

    public record CliffsConfiguration(BlockStateProvider provider, BlockPredicate replaceable, BlockPredicate passthrough, boolean test) implements FeatureConfiguration {
        public static final Codec<CliffsConfiguration> CODEC = RecordCodecBuilder.create(builder -> builder.group(
            BlockStateProvider.CODEC.fieldOf("to_place").forGetter(CliffsConfiguration::provider),
            BlockPredicate.CODEC.fieldOf("replaceable").forGetter(CliffsConfiguration::replaceable),
            BlockPredicate.CODEC.fieldOf("passthrough").forGetter(CliffsConfiguration::passthrough),
            Codec.BOOL.optionalFieldOf("test", false).forGetter(CliffsConfiguration::test)
        ).apply(builder, CliffsConfiguration::new));
    }
}
