package voidsong.naturalphilosophy.common.worldgen.features;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;
import net.minecraft.world.level.material.Fluids;
import voidsong.naturalphilosophy.common.NPTags;
import voidsong.naturalphilosophy.common.blocks.interfaces.GrowingPlantBlockExtension;
import voidsong.naturalphilosophy.common.worldgen.features.CliffsFeature.CliffsConfiguration;

import javax.annotation.Nullable;

public class CliffsFeature extends Feature<CliffsConfiguration> {
    public CliffsFeature(Codec<CliffsConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<CliffsConfiguration> context) {
        CliffsConfiguration config = context.config();
        WorldGenLevel level = context.level();
        BlockPos origin = context.origin();


        // Pre-process to mark overhang depth for all columns up to 6 blocks deep; any deeper starts removing columns that are deep enough to look good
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
        // Remove all one to two block thick overhangs without any other overhangs within a 3x3 area centered on them, or those with only one adjacent overhang
        // These mess up detection by being processed as overhangs to be avoided placement for & overhangs to not place by
        for (int i = 0; i < 16; i++)
            for (int j = 0; j < 16; j++)
                if (overhangDepth[i+1][j+1] < 3 && overhangDepth[i+1][j+1] > 0) {
                    // Variables for sub-iteration
                    int neighbors = 0;
                    int contiguous = 0;
                    int overhangs = 0;
                    boolean single = true;
                    int centerHeight = getHeight(level, mut.setWithOffset(origin, i, 0, j));
                    // Iterate a 3x3 area centered on this block
                    for (int k = -1; k < 2; k++)
                        for (int l = -1; l < 2; l++)
                            if (!(k == 0 && l == 0)) {
                                // Mark neighbors in the entire 3x3 area
                                if (overhangDepth[i + 1 + k][j + 1 + l] != 0) neighbors++;
                                // Mark wholly adjacent neighbors that are contiguous or overhangs
                                if (overhangDepth[i+1][j+1] == 1 && centerHeight - getHeight(level, mut.setWithOffset(origin, i + k, 0, j + l)) < 2 && (k == 0 || l == 0)) {
                                    contiguous++;
                                    if (overhangDepth[i + 1 + k][j + 1 + l] != 0) overhangs++;
                                    if (overhangDepth[i + 1 + k][j + 1 + l] > 2 || (overhangDepth[i + 1 + k][j + 1 + l] == 2 && overhangDepth[i + 1 - k][j + 1 - l] != 1)) single = false;
                                }
                            }
                    // If this column has no other overhangs in its 3x3 context, remove it no matter if it is contiguous
                    if (neighbors == 0) {
                        removeOverhangColumn(origin, level, i, j, centerHeight - 1, overhangDepth[i+1][j+1] == 2);
                        overhangDepth[i+1][j+1] = 0;
                    // If this column has one one-block-thick neighbor or two one-block-thick neighbors across from each other, remove it
                    } else if ((overhangs == 1 || (overhangs == 2 && single)) && overhangs == contiguous) {
                        removeOverhangColumn(origin, level, i, j, centerHeight - 1, overhangDepth[i+1][j+1] == 2);
                        overhangDepth[i+1][j+1] = 0;
                    // If this column has no contiguous neighbors, remove it
                    } else if (contiguous == 0 && overhangDepth[i+1][j+1] == 1) {
                        removeOverhangColumn(origin, level, i, j, centerHeight - 1, overhangDepth[i+1][j+1] == 2);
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
                // Get the adjacent directions in which where is an overhang discontinuity in the cliff face, processing before any continues to fill the entire array
                boolean contiguous = false;
                for (Direction offset : Direction.Plane.HORIZONTAL) {
                    // Get the surface height to determine if this direction has potential to be an overhang
                    int surfaceHeight = switch (offset) {
                        case NORTH -> northHeight;
                        case EAST -> eastHeight;
                        case SOUTH -> southHeight;
                        case WEST -> westHeight;
                        default -> Integer.MIN_VALUE;
                    };
                    // Process overhangs where the adjacent column in this direction is higher than the central column
                    if (surfaceHeight > centerHeight + 1) {
                        // Offset-modified array indices
                        int offsetX = i + offset.getStepX();
                        int offsetZ = j + offset.getStepZ();
                        // Only process for indices within the overhang depth array size, to avoid false positives or AIOOB errors
                        if (Math.max(offsetX, offsetZ) < 17 && Math.min(offsetX, offsetZ) > -2) {
                            // Check whether there is an adjacent overhang which has a gap between the lower side of the overhang and the top of this column
                            if (overhangDepth[offsetX + 1][offsetZ + 1] < (surfaceHeight - centerHeight) && overhangDepth[offsetX + 1][offsetZ + 1] > 0) {
                                overhangDiscontinuityDirections[i + 1][j + 1][offset.get2DDataValue()] = true;
                                caveLipEdge[i + 1][j + 1] = true;
                            // If the adjacent column is three or more blocks taller than the central column, this cliff does count as contiguous
                            } else if (surfaceHeight - centerHeight > 2) {
                                contiguous = true;
                            }
                        }
                    // Process overhangs where the central column is higher than the adjacent column
                    } else if (centerHeight > surfaceHeight + 1) {
                        // If this column has no overhang or the adjacent column has a drop shorter than this column's overhang, this column is contiguous with it
                        if (overhangDepth[i + 1][j + 1] == 0 || ((centerHeight - surfaceHeight) <= overhangDepth[i + 1][j + 1])) contiguous = true;
                        // Otherwise, this column is discontiguous with the adjacent column across its overhang
                        else if (overhangDepth[i + 1][j + 1] > 0)
                            overhangDiscontinuityDirections[i + 1][j + 1][offset.get2DDataValue()] = true;
                    }
                }
                // Check if we're on a cliff lip (low depth, flat height profile) based on the top of this block column if run at the surface
                if (overhangDepth[i+1][j+1] > 0 && overhangDepth[i+1][j+1] < 4 && (max - blockY < 3) && (overhangDepth[i+1][j+1] < centerHeight - min || overhangDepth[i+1][j+1] < 2)) continue;
                // Add to the potential amendment placement area if we are just on the border
                if ((max - min) == 2 && !(max > maxAdjacent)) cliffAmendmentPlacement[i + 1][j + 1] = true;
                if (centerHeight - min == 2 && centerHeight == max) cliffUpslopeAmendment[i + 1][j + 1] = true;
                if ((Math.abs(northHeight - southHeight) == 4 || Math.abs(eastHeight - westHeight) == 4) && maxAdjacent - centerHeight == 2) cliffPaneAmendmentTall[i + 1][j + 1] = true;
                if ((Math.abs(northHeight - southHeight) == 3 || Math.abs(eastHeight - westHeight) == 3) && centerHeight - min == 2) cliffPaneAmendment[i + 1][j + 1] = true;
                if (max - min == 3 && centerHeight - min == 1) cliffPaneAmendmentShort[i + 1][j + 1] = true;
                // Use the height difference we need to check to ensure this is a cliff (max - min >= 3) or a one-block spire (max > maxAdjacent)
                if ((max - min) < 3 && !(max > maxAdjacent && (max - min) == 2)) continue;
                // Update the cave lip edge array and continue
                if (caveLipEdge[i + 1][j + 1] && !contiguous) continue;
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
                    Direction overhang = null;
                    Direction opposite = null;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent cliff column and drop columns
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Increment the number of discontinuous overhang drops and cliff columns opposite them adjacent to this block
                        if (overhangDiscontinuityDirections[i][j][offset.get2DDataValue()]) {
                            // Increment drops
                            drops++;
                            // Increment any opposing cliff columns provided they are also not discontinuous
                            if (cliffPlacement[i + offset.getOpposite().getStepX()][j + offset.getOpposite().getStepZ()] && !overhangDiscontinuityDirections[i][j][offset.getOpposite().get2DDataValue()]) opposite = offset;
                            else overhang = offset;
                        }
                        // Increment the number of adjacent cliff blocks that are not discontinuous
                        else if (cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] && !overhangDiscontinuityDirections[i][j][offset.get2DDataValue()]) cliffs++;
                    }
                    // Fill in four cliffs or drops columns
                    if (drops > 0 && cliffs + drops == 4) cliffPlacement[i][j] = true;
                    // Check and fill in J-hook columns, ones where one cliff column is adjacent, and the other is offset back one block
                    if (drops == 2 && cliffs == 1 && overhang != null && opposite != null) {
                        cliffPlacement[i][j] = true;
                        cliffPlacement[i+overhang.getOpposite().getStepX()][j+overhang.getOpposite().getStepZ()] = true;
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
        // Remove long, single-column thick "panes" of cliff columns that have no contiguous panes up- or down- slope
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++) {
                boolean pane = false;
                if (cliffPaneAmendmentTall[i][j]) {
                    // The pane-detection checks for one or two parallel offset single-width pane columns that are tall, then checks to make sure there's no cliff columns of any type in the perpendicular direction
                    if (cliffPaneAmendmentTall[i-1][j] && cliffPaneAmendmentTall[i+1][j] && !(cliffPlacement[i][j-1] || cliffPlacement[i][j+1])) pane = true;
                    else if (cliffPaneAmendmentTall[i][j-1] && cliffPaneAmendmentTall[i][j+1] && !(cliffPlacement[i-1][j] || cliffPlacement[i+1][j])) pane = true;
                }
                if (cliffPaneAmendment[i][j] && !cliffPaneAmendmentShort[i][j]) {
                    // The pane-detection checks for one or two parallel offset single-width pane columns that are not short, then checks to make sure there's no cliff columns of any type in the perpendicular direction
                    if ((cliffPaneAmendment[i - 1][j] && !cliffPaneAmendmentShort[i - 1][j]) && (cliffPaneAmendment[i + 1][j] && !cliffPaneAmendmentShort[i + 1][j]) && !(cliffPlacement[i][j - 1] || cliffPlacement[i][j + 1])) pane = true;
                    else if ((cliffPaneAmendment[i][j - 1] && !cliffPaneAmendmentShort[i][j - 1]) && (cliffPaneAmendment[i][j + 1] && !cliffPaneAmendmentShort[i][j + 1]) && !(cliffPlacement[i - 1][j] || cliffPlacement[i + 1][j])) pane = true;
                }
                // If any of the above two conditions are satisfied (one single-column thick pane of cliffs) we remove this column from placement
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
                    int offsetHeight, surroundings = 0;
                    int height = getHeight(level, mut.setWithOffset(origin, i-1, 0, j-1));
                    Direction cw, ccw, move = null;
                    boolean flat = false;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent columns & get the max height difference
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Surroundings does not increment for discontinuous contact across cliff overhangs even if cliff placement is present
                        if (cliffPlacement[i + offset.getStepX()][j + offset.getStepZ()] && !overhangDiscontinuityDirections[i][j][offset.get2DDataValue()]) {
                            surroundings++;
                            offsetHeight = getHeight(level, mut.setWithOffset(origin, i-1+offset.getStepX(), 0, j-1+offset.getStepZ()));
                            if (offsetHeight == height) flat = true;
                            // Mark the movement direction if the adjoining column has a smaller than two block drop
                            if (height -2 < offsetHeight) move = offset.getOpposite();
                            // Otherwise, potentially mark the movement direction pending further analysis if the adjoining column has an exactly two block drop that's not a cliff foot and there's a path for the sweep to move down
                            if (height -2 == offsetHeight && cliffUpslopeAmendment[i + -offset.getStepX()][j + -offset.getStepZ()] && !cliffPaneAmendmentShort[i + offset.getStepX()][j + offset.getStepZ()]) {
                                cw = offset.getClockWise();
                                ccw = offset.getCounterClockWise();
                                // In both the clockwise and counterclockwise rotations, check if there is a cliff pane of one block in width that we would sweep along the top of, and mark the sweep direction if so
                                if (cliffPlacement[i + cw.getStepX()][j + cw.getStepZ()] && !arrayGetOrDefault(cliffPlacement, i, j, cw, cw, true) && !cliffPlacement[i + ccw.getStepX()][j + ccw.getStepZ()])
                                    move = offset.getOpposite();
                                if (cliffPlacement[i + ccw.getStepX()][j + ccw.getStepZ()] && !arrayGetOrDefault(cliffPlacement, i, j, ccw, ccw, true) && !cliffPlacement[i + cw.getStepX()][j + cw.getStepZ()])
                                    move = offset.getOpposite();
                            }
                        }
                    }
                    // If the origin column has two or more adjacent columns and the direction of travel has been specified, we check to place the amendment pane
                    if (surroundings >= 2 && move != null) {
                        // Set up search variables
                        int count = 1;
                        int xOffset = i + move.getStepX();
                        int zOffset = j + move.getStepZ();
                        boolean lastValid = true;
                        boolean sides = false, equalHeight = false;
                        // While we are not outside the chunk, and we have amendment columns to continue into, continue searching
                        while (xOffset > 0 && xOffset < 18 && zOffset > 0 && zOffset < 18 && !cliffPlacement[xOffset][zOffset] && lastValid) {
                            // Update whether this column has a cliff to either side and is of equal height. These are updated regardless of whether this column is a potential continuation as they are used to fill in single columns later
                            sides = cliffPlacement[xOffset + move.getClockWise().getStepX()][zOffset + move.getClockWise().getStepZ()] || cliffPlacement[xOffset + move.getCounterClockWise().getStepX()][zOffset + move.getCounterClockWise().getStepZ()];
                            equalHeight = getHeight(level, mut.setWithOffset(origin, xOffset-1, 0, zOffset-1)) == height;
                            // If we have at least one perpendicular cliff column and the next amendment is at equal height to the pane, continue and mark this column as cliff
                            if (sides && equalHeight && cliffUpslopeAmendment[xOffset][zOffset]) {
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
                        // Fill in the original column if the next column would be placeable IF it had a two block drop; this catches several kinds of single-column two-block drops that should be filled in, including J-hooks
                        if (count == 1 && equalHeight && (flat || sides)) cliffPlacement[i][j] = true;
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


        // Pre-process the placement array to step down cleanly Manhattan distance from the cliff columns
        int[][] height = new int[24][24];
        int column, manhattan;
        // Initialize all cliff column values at their height and fill the rest with Integer.MIN_VALUE; we operate off of heightmap height which is 1 above the terrain; this is handled in the following placement
        for (int i = -4; i < 20; i++)
            for (int j = -4; j < 20; j++) {
                if (i >= 0 && i <= 15 && j >= 0 && j <= 15 && cliffPlacement[i+1][j+1]) height[i + 4][j + 4] = getHeight(level, mut.setWithOffset(origin, i, 0, j));
                else height[i + 4][j + 4] = Integer.MIN_VALUE;
            }
        // Iterate outwards from filled in cliff columns to provide heights to other columns
        for (int i = 0; i < 16; i++)
            for (int j = 0; j < 16; j++)
                if (cliffPlacement[i+1][j+1]) {
                    // Iterate the entire value out to 4 blocks in all directions, chosen to provide the best chance of blending
                    for (int k = -4; k <= 4; k++) for (int l = -4; l <= 4; l++) {
                        // Calculate manhattan distance for this column
                        manhattan = Math.abs(k) + Math.abs(l);
                        // If the manhattan distance is valid, calculate the height as the maximum of the existing height, one below the surface, and of the minimum of the surface/center height minus the manhattan distance
                        if (manhattan != 0 && manhattan < 5) height[i+k+4][j+l+4] = Math.max(Math.min(getHeight(level, mut.setWithOffset(origin, i+k, 0, j+l)), height[i+4][j+4]) - manhattan, height[i+k+4][j+l+4]);
                    }
                }
        // Place the amended placement array; this spills outside of the chunk by necessity to fill in the gentle slopes on the back ends of cliffs
        for (int i = -4; i < 20; i++) {
            for (int j = -4; j < 20; j++) {
                // We filter based on what columns have been
                if ((column = height[i+4][j+4]) > Integer.MIN_VALUE) {
                    int surface = getHeight(level, mut.setWithOffset(origin, i, 0, j));
                    // Place the cliff block if we don't need to passthrough it. Default passthrough is for all ores, stones, terracotta, etc.
                    mut.setWithOffset(origin, i, 0, j).setY(column);
                    boolean place;
                    // We only iterate up to a max of 16 blocks down as blocks that need amendment should not place below that
                    while ((place = config.replaceable.test(level, mut.move(Direction.DOWN))) || config.passthrough.test(level, mut) && (surface - mut.getY() < 16)) {
                        if (place) setCliffBlock(level, context.random(), mut, config.provider, config.provider, config.provider);
                    }
                    if (level.getBlockState(mut).canBeReplaced() && ((config.replaceable.test(level, mut.below())) || config.passthrough.test(level, mut.below()))) {
                        while ((place = config.replaceable.test(level, mut.move(Direction.DOWN))) || config.passthrough.test(level, mut) && (surface - mut.getY() < 16)) {
                            if (place) setCliffBlock(level, context.random(), mut, config.provider, config.provider, config.provider);
                        }
                    }
                    // Remove any grass or other plants that can't survive above the cliff; amend kelp
                    if (column == surface) {
                        BlockState relative = level.getBlockState(mut.setWithOffset(origin, i, 0, j ).setY(column));
                        if (!relative.canSurvive(level, mut)) {
                            if (relative.getBlock() instanceof GrowingPlantBlockExtension extension && extension.naturalphilosophy$hasRootsBlock())
                                level.setBlock(mut, extension.naturalphilosophy$getRootsBlock().defaultBlockState(), 3);
                            else {
                                level.setBlock(mut, getNonsolidReplacement(relative), 3);
                                relative = level.getBlockState(mut.move(Direction.UP));
                                if (!relative.canSurvive(level, mut)) level.setBlock(mut, getNonsolidReplacement(relative), 3);
                            }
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
     * Places the cliffs for this location; this function is to be kept until Rules-Based State Providers can collapse the states down to one provider call and not this mess
     * @param level {@link WorldGenLevel} this feature is placing in
     * @param random {@link RandomSource} for the block state providers
     * @param pos {@link BlockPos} position to place, incl. Y coordinate
     * @param stone {@link BlockStateProvider} state provider for stony biomes; intended to be stone but could be other blocks
     * @param sandstone {@link BlockStateProvider} state provider for sandy biomes; intended to be sandstone but could be other blocks
     * @param basalt {@link BlockStateProvider} state provider for basaltic biomes; intended to be raw basalt but could be other blocks
     */
    private static void setCliffBlock(WorldGenLevel level, RandomSource random, BlockPos pos, BlockStateProvider stone, BlockStateProvider sandstone, BlockStateProvider basalt) {
        // Get the biome once to reduce biome manager call time
        Holder<Biome> biome = level.getBiome(pos);
        // Check what biome this is and place cliff block accordingly
        if (biome.is(NPTags.Biomes.STONE_CLIFFS)) level.setBlock(pos, stone.getState(random, pos), 2);
        else if (biome.is(NPTags.Biomes.SANDSTONE_CLIFFS)) level.setBlock(pos, sandstone.getState(random, pos), 2);
        else if (biome.is(NPTags.Biomes.BASALT_CLIFFS)) level.setBlock(pos, basalt.getState(random, pos), 2);
    }

    /**
     * Gets the replacement state for this state, checking if it was waterlogged and returning water if so, air if not
     */
    private static BlockState getNonsolidReplacement(BlockState state) {
        return state.hasProperty(BlockStateProperties.WATERLOGGED) && state.getValue(BlockStateProperties.WATERLOGGED) ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
    }

    /**
     * Filters out singular columns protruding above cliff faces that are placed inverse normal (upslope) of the cliff face
     * @param origin {@link BlockPos} origin of the Feature in the chunk
     * @param level {@link WorldGenLevel} this feature is placing in
     * @param i X offset from the origin location
     * @param j Z offset from the origin location
     * @param y Y coordinate of the top block to replace
     * @param two whether to replace a second block under this
     */
    private void removeOverhangColumn(BlockPos origin, WorldGenLevel level, int i, int j, int y, boolean two) {
        // Mutable BlockPos for this function
        MutableBlockPos mut = origin.mutable().setWithOffset(origin, i, 0, j ).setY(y+1);
        // Variables for iteration
        BlockState relative = level.getBlockState(mut);
        BlockState replace = relative.getFluidState().isSourceOfType(Fluids.WATER) ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
        // Remove the overhang block and replace with the necessary air/water
        level.setBlock(mut.setY(y), replace, 2);
        // Replace a second overhang block with the necessary air/water if this overhang is two deep
        if (two) level.setBlock(mut.below(), replace, 2);
        // Remove any plant blocks above this and replace with the necessary blocks
        if (!relative.canSurvive(level, mut.setY(y+1))) {
            if (relative.getBlock() instanceof GrowingPlantBlockExtension extension && extension.naturalphilosophy$hasRootsBlock())
                level.setBlock(mut, extension.naturalphilosophy$getRootsBlock().defaultBlockState(), 2);
            else {
                level.setBlock(mut, replace, 3);
                relative = level.getBlockState(mut.move(Direction.UP));
                if (!relative.canSurvive(level, mut)) level.setBlock(mut, getNonsolidReplacement(relative), 2);
            }
        }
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

    /**
     * Filters out isolated patches of cliff columns up to a maximum contiguous square size from a placement array
     * @param columns Placement array to filter; must be 18 by 18
     * @param discontinuity Discontinuity array for the above placement array; must be 18 by 18 by 4
     * @param shallow Array of columns to consider as minimum height differential cliffs to filter; must be 18 by 18
     * @param feet Array of columns to consider as 'cliff feet' to filter; must be 18 by 18
     * @param amendment Array of columns to consider as 'almost cliffs' to filter; must be 18 by 18
     * @param maxContiguousSize Square side size maximum area to check. Maximum value 8, minimum value 1
     * @param maxInternalBlocks Maximum internal blocks the largest square size is allowed to have while still being removed
     */
    private void filterChunkArray(boolean[][] columns, boolean[][][] discontinuity, boolean[][] shallow, boolean[][] feet, boolean[][] amendment, int maxContiguousSize, int maxInternalBlocks) {
        // Clamp max contiguous size to [1,8] and determine the max array index from -1 it corresponds to
        maxContiguousSize = Math.clamp(maxContiguousSize, 1, 8);
        // Set up direction variable for array iteration to store edge inverse normal
        Direction normal;
        // Iterate the placement array column by column and check each available size up to the max at said column
        for (int i = 1; i < 17; i++) for (int j = 1; j < 17; j++) {
            // Internal square and external square arrays for later comparison
            int[] internal = new int[maxContiguousSize];
            int[] external = new int[maxContiguousSize];
            int[] passthrough = new int[maxContiguousSize];
            int[][] straddling = new int[maxContiguousSize][4];
            // Determine the actual maximum square size for this area, bounded by (chunk square + 1) blocks in all directions
            int offsetMax = Math.min(Math.min(maxContiguousSize, 17 - i), Math.min(maxContiguousSize, 17 - j));
            // Iterate the maximum size square we can check and append to the internal & external counts for each size as necessary
            for (int k = -1; k <= offsetMax; k++) for (int l = -1; l <= offsetMax; l++) {
                // If we have a column at this coordinate, process for each internal/external square
                if (columns[i+k][j+l]) {
                    // Get the minimum and maximum coordinate for determining which bucket we fit into
                    int min = Math.min(k, l);
                    int max = Math.max(k,l);
                    // Process for each index up to the max we can fit within the previously specified boundaries
                    for (int index = Math.max(0, max-1); index < maxContiguousSize; index++) {
                        // Get the interior direction normal to this column for this index, or null if it is not an edge
                        normal = getEdgeNormal(index+1, k, l);
                        // If the edge interior normal direction exists, increment external columns count IF there is no discontinuity and an adjacent column
                        if (normal != null && !discontinuity[i+k][j+l][normal.get2DDataValue()] && columns[i+k+normal.getStepX()][j+l+normal.getStepZ()]) {
                            // Always increment the external array no matter its status
                            external[index]++;
                            // Increment chunk-edge passthrough so we can remove some small patches crossing chunk borders
                            if (i+k == 0 || i+k == 17 || j+l == 0 || j+l == 17) {
                                if (getEdgePassthrough(shallow, amendment, i+k, j+l, normal)) passthrough[index]++;
                                if (shallow[i+k][j+l] || amendment[i+k][j+l]) straddling[index][0]++;
                                if (feet[i+k][j+l]) straddling[index][1]++;
                            }
                        // Otherwise, if we are within the internal square, increment internal columns count
                        } else if (min > -1 && max <= index) {
                            internal[index]++;
                            if (shallow[i+k][j+l] || amendment[i+k][j+l]) straddling[index][2]++;
                            if (feet[i+k][j+l]) straddling[index][3]++;
                        }
                    }
                }
            }
            // If we have any columns in the full processable square, process removals
            if (internal[maxContiguousSize - 1] != 0) {
                // Iterate up to the maximum possible square size from this column
                for (int k = 0; k < offsetMax; k++) for (int l = 0; l < offsetMax; l++) {
                    // Iterate through all internal square sizes which apply to this column and mark removal as necessary
                    boolean remove = false;
                    for (int index = Math.max(k, l); index < Math.min(offsetMax, internal[maxContiguousSize-1] <= maxInternalBlocks ? maxContiguousSize : maxContiguousSize - 1); index++) {
                        // Mark removal if this column is part of a cliff perpendicular to the chunk border with a shallow column with a cliff foot column adjoining it across that border
                        if (internal[index] > 1 && external[index] == 2 && straddling[index][0] == 2 && straddling[index][1] == 1 && internal[index] == straddling[index][2] && index < maxContiguousSize - 1) {
                            remove = true;
                            break;
                        }
                        // Mark removal if this column is part of a shallow patch straddling the edge of a cliff that may not be removed by other methods
                        if (internal[index] > 0 && getShallowPatchEdgePassthrough(internal, external, straddling, index, maxContiguousSize-1)) {
                            remove = true;
                            break;
                        }
                        // Mark removal if this column is part of a square that has no exterior connections or a single shallow connection crossing chunk boundaries
                        if (internal[index] > 0 && (external[index] == 0 || (external[index] == 1 && passthrough[index] == 1))) {
                            remove = true;
                            break;
                        }
                    }
                    // Remove the column from the array if at least one removal check has passed
                    if (remove) columns[i+k][j+l] = false;
                }
            }
        }
    }

    /**
     * Checks whether this column can be passed through on a chunk edge continuity check
     * @param shallow Array of columns to consider as minimum height differential cliffs to filter; must be 18 by 18
     * @param amendment Array of columns to consider as 'almost cliffs' to filter; must be 18 by 18
     * @param x X offset from the origin location.
     * @param z Z offset from the origin location.
     * @param normal Direction offset from this location to check the 'interior column'
     * @return boolean whether this column can be passed through if it has an adjacent column that also passes through across a chunk border
     */
    private boolean getEdgePassthrough(boolean[][] shallow, boolean[][] amendment, int x, int z, Direction normal) {
        return (shallow[x][z] || amendment[x][z]) && (shallow[x+normal.getStepX()][z+normal.getStepZ()] || amendment[x+normal.getStepX()][z+normal.getStepZ()]);
    }

    /**
     * Checks whether this column can be passed through on a chunk edge continuity check for shallow patches straddling chunk boundaries
     * @param internal int[] the length of the max contiguous size -1 containing the number of columns present inside that size square
     * @param external int[] the length of the max contiguous size -1 containing the number of adjacent external columns present around that size square
     * @param shallow int[][] containing the number of shallow cliff, cliff foot columns for the external and internal squares respectively for this size
     * @param index the index to evaluate the arrays at
     * @param maxContiguousSize the maximum horizontal size of the squares being checked; used to determine maximum patch size allowable without a foot column
     */
    private boolean getShallowPatchEdgePassthrough(int[] internal, int[] external, int[][] shallow, int index, int maxContiguousSize) {
        // If this square has an interior wholly of 'shallow' columns (minimum height cliffs, amendments) then mark removal if we have at least one cliff foot column or a size under maxContiguousSize and the exterior is entirely cliff feet
        if (shallow[index][2] == internal[index] && (shallow[index][2] < maxContiguousSize || shallow[index][3] > 0) && shallow[index][1] == external[index]) return true;
        // If this square has an interior wholly of 'cliff foot' columns then mark removal if the exterior is entirely 'shallow' columns and has at least one cliff foot column or a size under maxContiguousSize
        if (shallow[index][3] == internal[index] && (shallow[index][0] < maxContiguousSize || shallow[index][1] > 0) && shallow[index][0] == external[index]) return true;
        // Default return if neither of the above are true
        return false;
    }

    /**
     * Returns the inverse edge normal direction, to be used for checking discontinuities across square edges found from iterating cliff column arrays
     * @param size Maximum size of the "internal" square from {@link CliffsFeature#filterChunkArray} to use for determining edge location
     * @param k X offset from the origin location. Minimum value -1, maximum value size
     * @param l Z offset from the origin location. Minimum value -1, maximum value size
     * @return Direction inverse to the normal of the edge direction for use in checking overhang discontinuity, or null if none applies
     */
    @Nullable
    private Direction getEdgeNormal(int size, int k, int l) {
        if (k == l || (Math.max(k,l) == size && Math.min(k,l) == -1)) return null;
        return k == -1 ? Direction.EAST : l == -1 ? Direction.SOUTH : k == size ? Direction.WEST : l == size ?  Direction.NORTH : null;
    }

    /**
     * Filters out thin 'panes' of cliff columns from a placement array
     * @param columns Placement array to filter; must be 18 by 18
     * @param discontinuity Discontinuity array for the above placement array; must be 18 by 18 by 4
     * @param feet Array of columns to consider as 'cliff feet' to filter; must be 18 by 18
     * @param panes Array of columns to consider as 'cliff panes' to filter; must be 18 by 18
     */
    private void filterChunkPanes(boolean[][] columns, boolean[][][] discontinuity, boolean[][] feet, boolean[][] panes) {
        // Iterate the placement array column by column and check both arrangements of tall panes/normal panes
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++) {
                int k = 0,l = 0;
                boolean pane = false;
                // Mark pane columns contiguous to two parallel offset pane columns, with at most one foot column normal to that axis and no non-foot columns normal to that axis
                if (panes[i][j]) {
                    if (panes[i-1][j] && panes[i+1][j]) {
                        if (columns[i][j-1] || columns[i][j+1]) break;
                        pane = true;
                        l = feet[i][j-1] ? -1 : feet[i][j+1] ? 1 : 0;
                    } else if (panes[i][j-1] && panes[i][j+1]) {
                        if (columns[i-1][j] || columns[i+1][j]) break;
                        pane = true;
                        k = feet[i-1][j] ? -1 : feet[i+1][j] ? 1 : 0;
                    }
                }
                // Mark cliff foot columns parallel to one or two other foot columns with no other adjacent columns
                else if (feet[i][j]) {
                    if (feet[i-1][j] || feet[i+1][j]) {
                        if (columns[i][j-1] || columns[i][j+1]) break;
                        pane = true;
                    } else if (feet[i][j-1] || feet[i][j+1]) {
                        if (columns[i-1][j] || columns[i+1][j]) break;
                        pane = true;
                    }
                }
                // If any of the above conditions are satisfied (one single-column thick pane of cliffs) we remove this column from placement
                if (pane) columns[i][j] = false;
                // If there was an identified cliff foot column for this column, remove that as well
                if (k != 0) columns[i+k][j] = false;
                if (l != 0) columns[i][j+l] = false;
            }

        // Re-add any removed tall-pane or pane columns that are between two cliff columns after the above removals
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (panes[i][j] && !columns[i][j]) {
                    int surroundings = 0;
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        surroundings += columns[i + offset.getStepX()][j + offset.getStepZ()] ? 1 : 0;
                    }
                    if (surroundings > 1) columns[i][j] = true;
                }
    }

    /**
     * Filters out singular columns protruding above cliff faces that are placed inverse normal (upslope) of the cliff face
     * @param origin {@link BlockPos} origin of the Feature in the chunk
     * @param level {@link WorldGenLevel} this feature is placing in
     * @param columns Placement array to filter; must be 18 by 18
     * @param discontinuity Discontinuity array for the above placement array; must be 18 by 18 by 4
     */
    private void filterChunkProtrusions(BlockPos origin, WorldGenLevel level, boolean[][] columns, boolean[][][] discontinuity) {
        // Mutable BlockPos for this function
        MutableBlockPos mut = origin.mutable();
        // Iterate the placement array column by column and check whether this column should be amended
        // These occur in single columns where one column satisfies the cliff height (>= 3 block change) but the rest of its "block pane" does not
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (columns[i][j]) {
                    // Set up search variables
                    int centerHeight = getHeight(level, mut.setWithOffset(origin, i-1, 0, j-1));
                    int surroundings = 0;
                    int maxHeightDiff = Integer.MIN_VALUE;
                    int squareSurroundings = 0;
                    boolean equalHeightColumns = false;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent columns & get the max height difference
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Surroundings does not increment for discontinuous contact across cliff overhangs even if cliff placement is present
                        if (columns[i + offset.getStepX()][j + offset.getStepZ()] && !discontinuity[i][j][offset.get2DDataValue()]) {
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
                                if (columns[i+k][j+l] && !(k == 0 && l == 0)) {
                                    if(centerHeight == getHeight(level, mut.setWithOffset(origin, i-1+k, 0, j-1+l))) equalHeightColumns = true;
                                    squareSurroundings++;
                                }
                    }
                    // If the above criterion are satisfied (nearby columns count was incremented, none equal in height to the central column), remove this column from the placement array
                    if (squareSurroundings > 0 && squareSurroundings < 4 && !equalHeightColumns) columns[i][j] = false;
                }
    }

    /**
     * Amends the top of cliff columns that are not steep enough to be in the first pass but should be via proximity
     * @param origin {@link BlockPos} origin of the Feature in the chunk
     * @param level {@link WorldGenLevel} this feature is placing in
     * @param columns Placement array to filter; must be 18 by 18
     * @param discontinuity Discontinuity array for the above placement array; must be 18 by 18 by 4
     * @param tops Array of columns to consider as 'cliff tops; must be 18 by 18
     * @param feet Array of columns to consider as 'cliff feet'; must be 18 by 18
     */
    private void amendCliffTops(BlockPos origin, WorldGenLevel level, boolean[][] columns, boolean[][][] discontinuity, boolean[][] tops, boolean[][] feet) {
        // Mutable BlockPos for this function
        MutableBlockPos mut = origin.mutable();
        // Iterate the placement array column by column and check whether this column should be amended
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (tops[i][j] && !columns[i][j]) {
                    // Set up search variables
                    int offsetHeight, surroundings = 0;
                    int height = getHeight(level, mut.setWithOffset(origin, i-1, 0, j-1));
                    Direction cw, ccw, move = null, potential = null;
                    boolean flat = false;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent columns & get the max height difference
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Height of the offset column to test whether we can continue
                        offsetHeight = getHeight(level, mut.setWithOffset(origin, i-1+offset.getStepX(), 0, j-1+offset.getStepZ()));
                        // Surroundings does not increment for discontinuous contact across cliff overhangs even if cliff placement is present
                        if (columns[i + offset.getStepX()][j + offset.getStepZ()] && !discontinuity[i][j][offset.get2DDataValue()]) {
                            surroundings++;
                            if (offsetHeight == height) flat = true;
                            // Mark the movement direction if the adjoining column has a smaller than two block drop
                            if (height -2 < offsetHeight) move = offset.getOpposite();
                            // Otherwise, potentially mark the movement direction pending further analysis if the adjoining column has an exactly two block drop that's not a cliff foot and there's a path for the sweep to move down
                            if (height -2 == offsetHeight && tops[i + -offset.getStepX()][j + -offset.getStepZ()] && !feet[i + offset.getStepX()][j + offset.getStepZ()]) {
                                cw = offset.getClockWise();
                                ccw = offset.getCounterClockWise();
                                // In both the clockwise and counterclockwise rotations, check if there is a cliff pane of one block in width that we would sweep along the top of, and mark the sweep direction if so
                                if (columns[i + cw.getStepX()][j + cw.getStepZ()] && !arrayGetOrDefault(columns, i, j, cw, cw, true) && !columns[i + ccw.getStepX()][j + ccw.getStepZ()])
                                    move = offset.getOpposite();
                                if (columns[i + ccw.getStepX()][j + ccw.getStepZ()] && !arrayGetOrDefault(columns, i, j, ccw, ccw, true) && !columns[i + cw.getStepX()][j + cw.getStepZ()])
                                    move = offset.getOpposite();
                            }
                        }
                        // Mark a secondary potential direction with lower priority; we do not want to overwrite so it has a second variable
                        if (!columns[i + offset.getStepX()][j + offset.getStepZ()] && !discontinuity[i][j][offset.get2DDataValue()] && !tops[i + offset.getStepX()][j + offset.getStepZ()]) {
                            // Mark only if it's not outside the chunk & has the same height; this should ensure we can amend cliffs with one gap that is not a cliff column
                            if (offsetHeight == height && arrayGetOrDefault(columns, i, j, offset, offset, false)) potential = offset.getOpposite();
                        }
                    }
                    // Copy potential over to main if there is no main movement direction
                    if (move == null && potential != null) move = potential;
                    // If the origin column has two or more adjacent columns and the direction of travel has been specified, we check to place the amendment pane
                    if ((surroundings >= 2 || potential != null) && move != null) {
                        // Set up search variables
                        int count = 1;
                        int xOffset = i + move.getStepX();
                        int zOffset = j + move.getStepZ();
                        boolean lastValid = true;
                        boolean sides = false, equalHeight = false;
                        // While we are not outside the chunk, and we have amendment columns to continue into, continue searching
                        while (xOffset > 0 && xOffset < 18 && zOffset > 0 && zOffset < 18 && !columns[xOffset][zOffset] && lastValid) {
                            // Direction updates
                            cw = move.getClockWise();
                            ccw = move.getCounterClockWise();
                            // Update whether this column has a cliff to either side and is of equal height. These are updated regardless of whether this column is a potential continuation as they are used to fill in single columns later
                            sides = columns[xOffset + cw.getStepX()][zOffset + cw.getStepZ()] || columns[xOffset + ccw.getStepX()][zOffset + ccw.getStepZ()];
                            equalHeight = getHeight(level, mut.setWithOffset(origin, xOffset-1, 0, zOffset-1)) == height;
                            // If we have at least one perpendicular cliff column and the next amendment is at equal height to the pane, continue and mark this column as cliff
                            if (sides && equalHeight && tops[xOffset][zOffset]) {
                                count++;
                                columns[xOffset][zOffset] = true;
                            // Otherwise, we exit early by telling the while loop that the last column was invalid
                            } else {
                                lastValid = false;
                            }
                            // Update offsets last to ensure we have continuity through the entire loop body
                            xOffset = xOffset + move.getStepX();
                            zOffset = zOffset + move.getStepZ();
                        }
                        // If we placed one or more columns that are not the origin column, mark the origin column as a cliff as well
                        if (count > 1) columns[i][j] = true;
                        // Fill in the original column if the next column would be placeable IF it had a two block drop; this catches several kinds of single-column two-block drops that should be filled in, including J-hooks
                        if (count == 1 && equalHeight && (flat || sides)) columns[i][j] = true;
                        // Fill in the connecting column if this column was placed with a one block gap from its nearest column
                        if (count > 1 && potential != null) columns[i+move.getOpposite().getStepX()][j+move.getOpposite().getStepZ()] = true;
                    }
                }
        // Iterate the placement array column by column a second time and add small amendments not caught above
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (tops[i][j] && !columns[i][j]) {
                    // Set up search variables
                    int surroundings = 0;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent columns & get the max height difference
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Surroundings does not increment for discontinuous contact across cliff overhangs even if cliff placement is present
                        if (columns[i + offset.getStepX()][j + offset.getStepZ()] && !discontinuity[i][j][offset.get2DDataValue()]) surroundings++;
                    }
                    // If we have three contiguous cliff columns, fill in this column; this ensures we have continuity even in situations the above cannot place it in
                    if (surroundings == 3) columns[i][j] = true;
                }
    }

    /**
     * Amends the overhang cliff columns that are to shallow to be included in the first pass but should be via proximity
     * @param origin {@link BlockPos} origin of the Feature in the chunk
     * @param level {@link WorldGenLevel} this feature is placing in
     * @param columns Placement array to filter; must be 18 by 18
     * @param discontinuity Discontinuity array for the above placement array; must be 18 by 18 by 4
     * @param depth Overhang depth array for the above placement array; must be 18 by 18
     */
    private void amendOverhangs(BlockPos origin, WorldGenLevel level, boolean[][] columns, boolean[][][] discontinuity, byte[][] depth) {
        // Mutable BlockPos for this function
        MutableBlockPos mut = origin.mutable();
        // Iterate the placement array column by column and check whether this column should be amended
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (depth[i][j] > 0 && !columns[i][j]) {
                    int drops = 0;
                    int cliffs = 0;
                    boolean chunk = false;
                    Direction overhang = null;
                    Direction opposite = null;
                    Direction discontinuous = null;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent cliff column and drop columns
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Increment the number of discontinuous overhang drops and cliff columns opposite them adjacent to this block
                        if (discontinuity[i][j][offset.get2DDataValue()]) {
                            // Increment drops
                            drops++;
                            // Increment any opposing cliff columns provided they are also not discontinuous
                            if (columns[i + offset.getOpposite().getStepX()][j + offset.getOpposite().getStepZ()] && !discontinuity[i][j][offset.getOpposite().get2DDataValue()]) opposite = offset;
                            else overhang = offset;
                        }
                        // Increment the number of adjacent cliff blocks that are not discontinuous
                        else if (columns[i + offset.getStepX()][j + offset.getStepZ()] && !discontinuity[i][j][offset.get2DDataValue()]) {
                            cliffs++;
                            discontinuous = offset.getOpposite();
                            if (Math.min(i+offset.getStepX(), j+offset.getStepZ()) == 0 || Math.max(i+offset.getStepX(), j+offset.getStepZ()) == 17) chunk = true;
                        }
                    }
                    // Fill in columns with four adjacent cliffs or drops
                    if (drops > 0 && cliffs + drops == 4) columns[i][j] = true;
                    // Check and fill in J-hook columns, ones where one cliff column is adjacent
                    if (drops == 2 && cliffs == 1 && overhang != null && opposite != null) {
                        columns[i][j] = true;
                    // Fill in columns with true diagonals that are missing due to being short overhangs
                    } else if (drops == 2) {
                        // Get the center height to compare to
                        mut = mut.setWithOffset(origin, i -1, 0, j -1);
                        int center = getHeight(level, mut);
                        // Ensure this column has diagonal neighbors and is at the same height as them
                        boolean diagonals = (columns[i+1][j+1] && columns[i-1][j-1]) && getHeight(level, mut.setWithOffset(origin, i -2, 0, j -2)) == center && getHeight(level, mut.setWithOffset(origin, i, 0, j)) == center;
                        diagonals = diagonals || ((columns[i-1][j+1] && columns[i+1][j-1]) && getHeight(level, mut.setWithOffset(origin, i -2, 0, j)) == center && getHeight(level, mut.setWithOffset(origin, i, 0, j -2)) == center);
                        // If the above is true, this column should be marked for cliffs
                        if (diagonals) columns[i][j] = true;
                    }
                    // Fill in columns with two parallel columns across this column and one overhang
                    if (drops > 0 && cliffs == 2 && opposite == null && !chunk) columns[i][j] = true;
                    // Fill in columns with one parallel column and one overhang, and one offset column at or above one block below this column
                    if (drops == 1 && cliffs == 1 && discontinuous != null && overhang != null) {
                        boolean height = getHeight(level, mut.setWithOffset(origin, i-1, 0, j-1)) -1 <= getHeight(level, mut.move(overhang).move(discontinuous));
                        columns[i][j] = columns[i+overhang.getStepX()+discontinuous.getStepX()][j+overhang.getStepZ()+discontinuous.getStepZ()] && height;
                    }
                }
        // Iterate the placement array column by column and check whether this column should be amended a second time (other than J-hooks), to produce a second-order approximation of iterating recursively
        // This is necessary because a lot of these amendments can chain on top of each other, and so we want to see left-over single columns filled in for being surrounded by cliffs
        // J-hooks are not evaluated for this run because they do not amend single "surrounded" blocks/bookended chains of blocks and instead can add on to the end of clumps of columns and extend them into 'the void'
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (depth[i][j] > 0 && !columns[i][j]) {
                    int drops = 0;
                    int cliffs = 0;
                    boolean chunk = false;
                    Direction overhang = null;
                    Direction opposite = null;
                    Direction discontinuous = null;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent cliff column and drop columns
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // Increment the number of discontinuous overhang drops and cliff columns opposite them adjacent to this block
                        if (discontinuity[i][j][offset.get2DDataValue()]) {
                            // Increment drops
                            drops++;
                            // Mark any opposing cliff columns provided they are also not discontinuous
                            if (columns[i + offset.getOpposite().getStepX()][j + offset.getOpposite().getStepZ()] && !discontinuity[i][j][offset.getOpposite().get2DDataValue()]) opposite = offset;
                            else overhang = offset;
                        }
                        // Increment the number of adjacent cliff blocks that are not discontinuous
                        else if (columns[i + offset.getStepX()][j + offset.getStepZ()] && !discontinuity[i][j][offset.get2DDataValue()]) {
                            cliffs++;
                            discontinuous = offset.getOpposite();
                            if (Math.min(i+offset.getStepX(), j+offset.getStepZ()) == 0 || Math.max(i+offset.getStepX(), j+offset.getStepZ()) == 17) chunk = true;
                        }
                    }
                    // Fill in columns with four adjacent cliffs or drops
                    if (cliffs + drops == 4) columns[i][j] = true;
                    if (drops == 2) {
                        // Get the center height to compare to
                        mut = mut.setWithOffset(origin,i -1, 0, j -1);
                        int center = getHeight(level, mut);
                        // Ensure this column has diagonal neighbors and is at the same height as them
                        boolean diagonals = (columns[i+1][j+1] && columns[i-1][j-1]) && getHeight(level, mut.setWithOffset(origin, i -2, 0, j -2)) == center && getHeight(level, mut.setWithOffset(origin, i, 0, j)) == center;
                        diagonals = diagonals || ((columns[i-1][j+1] && columns[i+1][j-1]) && getHeight(level, mut.setWithOffset(origin, i -2, 0, j)) == center && getHeight(level, mut.setWithOffset(origin, i, 0, j -2)) == center);
                        // If the above is true, this column should be marked for cliffs
                        if (diagonals) columns[i][j] = true;
                    }
                    // Fill in columns with two parallel columns across this column and one overhang
                    if (drops > 0 && cliffs == 2 && opposite == null && !chunk) columns[i][j] = true;
                    // Fill in columns with one parallel column and one overhang, and one offset column at or above one block below this column
                    if (drops == 1 && cliffs == 1 && discontinuous != null && overhang != null) {
                        boolean height = getHeight(level, mut.setWithOffset(origin, i-1, 0, j-1)) -1 <= getHeight(level, mut.move(overhang).move(discontinuous));
                        columns[i][j] = columns[i+overhang.getStepX()+discontinuous.getStepX()][j+overhang.getStepZ()+discontinuous.getStepZ()] && height;
                    }
                }
        // Iterate the placement array column by column a single final time to amend almost-connected overhang blobs where the connecting column is a 3-deep overhang
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (depth[i][j] == 3 || depth[i][j] == 4) {
                    int xOffset, zOffset, height = getHeight(level, mut.setWithOffset(origin, i-1, 0, j-1));
                    Direction none = null;
                    Direction continuous = null;
                    boolean shallow = false;
                    // Search the directly adjacent columns (plus shape) to count the number of adjacent non- or deep- overhang columns, and non-cliff & non-discontinuous columns
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        // X and Z offset; stored for later use
                        xOffset = offset.getStepX();
                        zOffset = offset.getStepZ();
                        // Mark the direction of this column if it is not discontinuous, not a cliff, and higher than the center column
                        if (!discontinuity[i][j][offset.get2DDataValue()] && !columns[i+xOffset][j+zOffset] && getHeight(level, mut.setWithOffset(origin, i-1+xOffset, 0, j-1+zOffset)) > height) none = offset;
                        // Mark the direction of this column if it is not discontinuous, is a cliff, is not marked as an overhang (deep or none), and the opposite side is discontinuous
                        else if (columns[i+xOffset][j+zOffset] && !discontinuity[i][j][offset.get2DDataValue()] && discontinuity[i][j][offset.getOpposite().get2DDataValue()] && depth[i+xOffset][j+zOffset] == 0) continuous = offset;
                        // Mark if we have any contiguous short overhangs; they block this from placing
                        if (depth[i+xOffset][j+zOffset] < 3 && depth[i+xOffset][j+zOffset] > 0) shallow = true;
                    }
                    // Mark the column behind the center column if both of the above are true
                    if (none != null && continuous != null && !shallow && (i+none.getStepX() > 0 && i+none.getStepX() < 17 && j+none.getStepZ() > 0 && j+none.getStepZ() < 17)) columns[i+none.getStepX()][j+none.getStepZ()] = true;
                }
    }

    /**
     * Amends the overhang cliff columns that are to shallow to be included in the first pass but should be via proximity
     * @param origin {@link BlockPos} origin of the Feature in the chunk
     * @param level {@link WorldGenLevel} this feature is placing in
     * @param columns Placement array to filter; must be 18 by 18
     * @param discontinuity Discontinuity array for the above placement array; must be 18 by 18 by 4
     * @param depth Overhang depth array for the above placement array; must be 18 by 18
     */
    private void amendOverhangsDetailed(BlockPos origin, WorldGenLevel level, boolean[][] columns, boolean[][][] discontinuity, byte[][] depth) {
        // Mutable BlockPos for this function
        MutableBlockPos mut = origin.mutable();
        // Iterate the placement array column by column and check whether this column can start a line of amended cliffs along an overhang
        for (int i = 1; i < 17; i++)
            for (int j = 1; j < 17; j++)
                if (depth[i][j] > 0 && !columns[i][j]) {
                    Direction travel = null;
                    int xOffset, zOffset, discontinuities = 0;
                    // Search the directly adjacent columns to determine the plane in which the search will iterate
                    for (Direction offset : Direction.Plane.HORIZONTAL) {
                        xOffset = i + offset.getStepX();
                        zOffset = j + offset.getStepZ();
                        //Determine the travel direction from this column; we do not need to handle multiple directions because both must be bookended
                        if (depth[xOffset][zOffset] > 0 && !columns[xOffset][zOffset] && !discontinuity[i][j][offset.get2DDataValue()])
                            travel = offset;
                        if (discontinuity[i][j][offset.get2DDataValue()]) discontinuities++;
                    }
                    // If we have a travel direction, iterate along it as necessary
                    if (travel != null) {
                        // Backwards travel direction, for checking back as well as returning along the iteration
                        Direction opposite = travel.getOpposite();
                        // Integer offsets for clockwise/counterclockwise, to reduce re-calculation/calls
                        int cwX = travel.getClockWise().getStepX();
                        int cwZ = travel.getClockWise().getStepZ();
                        int ccwX = travel.getCounterClockWise().getStepX();
                        int ccwZ = travel.getCounterClockWise().getStepZ();
                        // Center height of this block; determines whether blocks are connected to determine the status of a valid endpoint in the case that it ends on a discontinuity that is not 3-way
                        int center = getHeight(level, mut.setWithOffset(origin, i - 1, 0, j - 1));
                        // Mark the 1-offset side blocks for use in determining if this is adjacent to a column that turns a corner but is still valid diagonally
                        boolean cw = columns[i + opposite.getStepX() + cwX][j + opposite.getStepZ() + cwZ] && ((center - getHeight(level, mut.setWithOffset(origin, i - 1 + cwX, 0, j - 1 + cwZ))) < depth[i][j]);
                        boolean ccw = columns[i + opposite.getStepX() + ccwX][j + opposite.getStepZ() + ccwZ] && ((center - getHeight(level, mut.setWithOffset(origin, i - 1 + ccwX, 0, j - 1 + ccwZ))) < depth[i][j]);
                        // Determine if the travel direction is valid
                        boolean travelling = (discontinuities == 3 || (columns[i + opposite.getStepX()][j + opposite.getStepZ()] && !discontinuity[i][j][opposite.get2DDataValue()]));
                        travelling = travelling || ((cw || ccw) && discontinuity[i][j][opposite.get2DDataValue()]);
                        // Update x and z offset coordinate & add variables for the Direction for a single allowed adjacent side
                        xOffset = i + travel.getStepX();
                        zOffset = j + travel.getStepZ();
                        Direction side = null;
                        boolean columnCW, columnCCW, triple = false, forward = false;
                        // Mark failure to continue if it is outside the chunk
                        travelling = travelling && (xOffset > 0 && xOffset < 18 && zOffset > 0 && zOffset < 18) && !discontinuity[i][j][travel.get2DDataValue()];
                        // If the travel direction is valid, and we are not outside the chunk, iterate along it as long as it stays so
                        while (travelling && depth[xOffset][zOffset] > 0 && !columns[xOffset][zOffset] && !forward) {
                            // Mark whether we have a contiguous adjacent column on either side
                            columnCW  = !discontinuity[xOffset][zOffset][travel.getClockWise().get2DDataValue()];
                            columnCCW = !discontinuity[xOffset][zOffset][travel.getCounterClockWise().get2DDataValue()];
                            // If the adjacent side direction is not updated, update it; otherwise check whether we are still valid to continue on
                            if (side == null) side = columnCW ? travel.getClockWise() : (columnCCW ? travel.getCounterClockWise() : null);
                            if (columnCW && side.equals(travel.getCounterClockWise()) || columnCCW && side.equals(travel.getClockWise())) travelling = false;
                            // Mark whether this is a forward- or triplicate-discontinuous column
                            forward = discontinuity[xOffset][zOffset][travel.get2DDataValue()];
                            triple = forward && discontinuity[xOffset][zOffset][travel.getClockWise().get2DDataValue()] && discontinuity[xOffset][zOffset][travel.getCounterClockWise().get2DDataValue()];
                            // Update offsets last to ensure we have continuity through the entire loop body
                            xOffset = xOffset + travel.getStepX();
                            zOffset = zOffset + travel.getStepZ();
                            // If the next offset would be outside the chunk, mark failure to continue iterating
                            travelling = travelling && (xOffset > 0 && xOffset < 18 && zOffset > 0 && zOffset < 18);
                        }
                        // If the travel was not stopped by an invalid end of the iteration, check for a valid end column
                        if (travelling) {
                            // Depth of the previous column
                            int previous = depth[xOffset+opposite.getStepX()][zOffset+opposite.getStepZ()];
                            // Center height of this block; determines whether blocks are connected to determine the status of a valid endpoint in the case that it ends on a discontinuity that is not 3-way
                            center = getHeight(level, mut.setWithOffset(origin, xOffset - 1 + opposite.getStepX(), 0, zOffset - 1 + opposite.getStepZ()));
                            // Mark the 1-offset side blocks for use in determining if this is adjacent to a column that turns a corner but is still valid diagonally
                            cw = columns[xOffset + cwX][zOffset + cwZ] && ((center - getHeight(level, mut.setWithOffset(origin, xOffset - 1 + cwX, 0, zOffset - 1 + cwZ))) < previous);
                            ccw = columns[xOffset + ccwX][zOffset + ccwZ] && ((center - getHeight(level, mut.setWithOffset(origin, xOffset - 1 + ccwX, 0, zOffset - 1 + ccwZ))) < previous);
                            // Determine if this iteration has a valid end-cap and back-iteration to mark cliffs is valid
                            travelling = triple || (columns[xOffset][zOffset] && !forward) || ((cw || ccw));
                        }
                        // If the end column is valid, iterate backwards and mark the cliffs
                        while (travelling && (xOffset != i || zOffset != j)) {
                            // Update offsets first to ensure we have continuity through the entire loop body
                            xOffset = xOffset + opposite.getStepX();
                            zOffset = zOffset + opposite.getStepZ();
                            // Mark column as a cliff
                            columns[xOffset][zOffset] = true;
                        }
                    }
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
