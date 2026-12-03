/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.pholser.junit.quickcheck.Property;
import com.pholser.junit.quickcheck.When;
import com.pholser.junit.quickcheck.generator.GenerationStatus;
import com.pholser.junit.quickcheck.generator.Size;
import com.pholser.junit.quickcheck.generator.java.lang.IntegerGenerator;
import com.pholser.junit.quickcheck.random.SourceOfRandomness;
import com.pholser.junit.quickcheck.runner.JUnitQuickcheck;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import io.usethesource.capsule.generators.vector.VectorGeneratorDefault;
import java.util.Collections;
import java.util.Random;
import org.junit.Test;
import org.junit.runner.JUnitCore;
import org.junit.runner.Result;

public class PersistentRelaxedVectorGeneratorShapeTest {
  private static final int TRIALS = 300;
  private static final int SEAM_SAMPLES = 40;

  @Size(min = 128, max = 128)
  private PersistentRelaxedVector<Integer> fixedSize;

  @Size(min = 600, max = 1500)
  private PersistentRelaxedVector<Integer> seamSize;

  private static VectorGeneratorDefault<PersistentRelaxedVector<Integer>> generator(
      String sizeField) throws NoSuchFieldException {
    VectorGeneratorDefault<PersistentRelaxedVector<Integer>> generator =
        new VectorGeneratorDefault<>();
    generator.configure(
        PersistentRelaxedVectorGeneratorShapeTest.class
            .getDeclaredField(sizeField)
            .getAnnotation(Size.class));
    generator.addComponentGenerators(
        Collections.singletonList(
            new IntegerGenerator() {
              private int next;

              @Override
              public Integer generate(SourceOfRandomness random, GenerationStatus status) {
                return next++;
              }
            }));
    return generator;
  }

  @Test
  public void slicingCanTrimBothEndsAndDeleteInside() throws Exception {
    VectorGeneratorDefault<PersistentRelaxedVector<Integer>> generator = generator("fixedSize");
    // Drop five, delete at index 32, then take 128. The cut removes 36 elements,
    // so it has to reach into the tree.
    final SourceOfRandomness sample =
        new SourceOfRandomness(new Random(1)) {
          private final int[] draws = {
            128, 5, 37, 1
          }; // Size, front and back padding, deletion count.
          private int next;

          @Override
          public double nextDouble(double min, double max) {
            return 0.45; // Select slicing.
          }

          @Override
          public int nextInt(int min, int max) {
            final int value = next < draws.length ? draws[next++] : 32;
            assertTrue(value >= min && value <= max);
            return value;
          }
        };
    final PersistentRelaxedVector<Integer> vector = generator.generate(sample, null);
    PersistentRelaxedVectorOccupancy.check(vector);
    assertEquals(128, vector.size());
    for (int i = 0; i < vector.size(); i++) {
      assertEquals(Integer.valueOf(5 + i + (i < 32 ? 0 : 1)), vector.get(i));
    }
  }

  @Test
  public void chunkConcatenationLeavesPartialLeavesAtSomeSeams() throws Exception {
    VectorGeneratorDefault<PersistentRelaxedVector<Integer>> generator = generator("seamSize");
    final SourceOfRandomness chunkConcat =
        new SourceOfRandomness(new Random(1)) {
          @Override
          public double nextDouble(double min, double max) {
            return 0.9; // Select chunk-concat.
          }
        };
    int withPartialTreeLeaf = 0;
    for (int i = 0; i < SEAM_SAMPLES; i++) {
      final PersistentRelaxedVector<Integer> vector = generator.generate(chunkConcat, null);
      PersistentRelaxedVectorOccupancy.check(vector);
      if (hasPartialTreeLeaf(vector)) {
        withPartialTreeLeaf++;
      }
    }
    assertTrue(
        withPartialTreeLeaf
            + " of "
            + SEAM_SAMPLES
            + " concatenated vectors have a partial tree leaf",
        withPartialTreeLeaf > 0);
  }

  // The enclosing test runs this class and reads its counts.
  public static class ShapeCensus {
    static int vectors;
    static int withRelaxedNode;
    static int withHead;
    static int withRegularTreeAndNoHead;
    static int withPartialTreeLeaf;

    @Property(trials = TRIALS)
    public void record(
        @Size(min = 0, max = 256) @When(seed = 1L) PersistentRelaxedVector<Integer> vector) {
      vectors++;
      if (hasRelaxedNode(vector.root)) {
        withRelaxedNode++;
      } else if (vector.root instanceof InnerVectorNode && vector.head.length == 0) {
        withRegularTreeAndNoHead++;
      }
      if (vector.head.length > 0) {
        withHead++;
      }
      if (hasPartialTreeLeaf(vector)) {
        withPartialTreeLeaf++;
      }
    }
  }

  private static boolean hasPartialTreeLeaf(PersistentRelaxedVector<?> vector) {
    return vector.root instanceof InnerVectorNode && hasPartialLeaf(vector.root);
  }

  private static boolean hasPartialLeaf(AbstractVectorNode<?> node) {
    if (node instanceof ContentVectorNode) {
      return ((ContentVectorNode<?>) node).content.length
          < PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
    }
    for (AbstractVectorNode<?> child : ((InnerVectorNode<?>) node).content) {
      if (hasPartialLeaf(child)) {
        return true;
      }
    }
    return false;
  }

  private static boolean hasRelaxedNode(AbstractVectorNode<?> node) {
    if (!(node instanceof InnerVectorNode)) {
      return false;
    }
    final InnerVectorNode<?> inner = (InnerVectorNode<?>) node;
    if (!inner.isRegular()) {
      return true;
    }
    for (AbstractVectorNode<?> child : inner.content) {
      if (hasRelaxedNode(child)) {
        return true;
      }
    }
    return false;
  }

  @Test
  public void generatedVectorsHaveRelaxedNodesHeadsAndRegularTrees() throws Exception {
    ShapeCensus.vectors = 0;
    ShapeCensus.withRelaxedNode = 0;
    ShapeCensus.withHead = 0;
    ShapeCensus.withRegularTreeAndNoHead = 0;
    ShapeCensus.withPartialTreeLeaf = 0;
    final Result result = new JUnitCore().run(new JUnitQuickcheck(ShapeCensus.class));
    assertEquals(result.getFailures().toString(), 0, result.getFailureCount());
    assertEquals(TRIALS, ShapeCensus.vectors);
    assertTrue(
        ShapeCensus.withRelaxedNode + " of " + TRIALS + " generated vectors have a Relaxed node",
        ShapeCensus.withRelaxedNode > 0);
    assertTrue(
        ShapeCensus.withHead + " of " + TRIALS + " generated vectors have a head",
        ShapeCensus.withHead > 0);
    assertTrue(
        ShapeCensus.withRegularTreeAndNoHead
            + " of "
            + TRIALS
            + " generated vectors have a Regular inner root, no Relaxed node and no head",
        ShapeCensus.withRegularTreeAndNoHead > 0);
    assertTrue(
        ShapeCensus.withPartialTreeLeaf
            + " of "
            + TRIALS
            + " generated vectors have a partial tree leaf",
        ShapeCensus.withPartialTreeLeaf > 0);
  }
}
