/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.core.PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.pholser.junit.quickcheck.From;
import com.pholser.junit.quickcheck.MinimalCounterexampleHook;
import com.pholser.junit.quickcheck.Property;
import com.pholser.junit.quickcheck.generator.GenerationStatus;
import com.pholser.junit.quickcheck.generator.Size;
import com.pholser.junit.quickcheck.generator.java.lang.IntegerGenerator;
import com.pholser.junit.quickcheck.random.SourceOfRandomness;
import com.pholser.junit.quickcheck.runner.JUnitQuickcheck;
import io.usethesource.capsule.Vector;
import io.usethesource.capsule.generators.vector.VectorGeneratorDefault;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.Test;
import org.junit.runner.JUnitCore;
import org.junit.runner.Result;

public class PersistentRelaxedVectorShrinkingTest {
  private static final int WIDTH = BIT_COUNT_OF_INDEX;
  private static final int SIZE = 4 * WIDTH - 1;

  private static PersistentRelaxedVector<Integer> slice() {
    Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < SIZE + 1; i++) {
      builder.pushBack(i == WIDTH ? 64 : 0);
    }
    return (PersistentRelaxedVector<Integer>) builder.freeze().delete(1);
  }

  private static boolean hasShortFirstChild(PersistentRelaxedVector<?> vector) {
    if (!(vector.root instanceof PersistentRelaxedVector.InnerVectorNode)) {
      return false;
    }
    PersistentRelaxedVector.InnerVectorNode<?> root =
        (PersistentRelaxedVector.InnerVectorNode<?>) vector.root;
    return !root.isRegular() && root.cumulativeSizes[0] == WIDTH - 1;
  }

  public static class FixedSlice extends VectorGeneratorDefault<PersistentRelaxedVector<Integer>> {
    @Override
    public PersistentRelaxedVector<Integer> generate(
        SourceOfRandomness random, GenerationStatus status) {
      return slice();
    }
  }

  // Only run by the enclosing test: the property deliberately fails on a short first child.
  public static class ShapeProbe implements MinimalCounterexampleHook {
    static PersistentRelaxedVector<?> minimum;

    @Property(trials = 1, onMinimalCounterexample = ShapeProbe.class)
    public void rejectsShortFirstChild(
        @From(FixedSlice.class) PersistentRelaxedVector<Integer> vector) {
      assertFalse(hasShortFirstChild(vector));
    }

    @Override
    public void handle(Object[] counterexample, Runnable replay) {
      minimum = (PersistentRelaxedVector<?>) counterexample[0];
    }
  }

  @Test
  public void quickcheckReducesCounterexampleWithoutLosingFailingShape() throws Exception {
    ShapeProbe.minimum = null;
    Result result = new JUnitCore().run(new JUnitQuickcheck(ShapeProbe.class));
    assertEquals(result.getFailures().toString(), 1, result.getFailureCount());
    assertNotNull(result.getFailures().toString(), ShapeProbe.minimum);
    PersistentRelaxedVectorOccupancy.check(ShapeProbe.minimum);
    assertTrue(ShapeProbe.minimum.size() < SIZE);
    assertTrue(hasShortFirstChild(ShapeProbe.minimum));
  }

  @Size(min = SIZE, max = SIZE)
  private PersistentRelaxedVector<Integer> fixedSize;

  @Test
  public void largeInputsHaveABoundedQueueOfStructuralAndValueShrinks() {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    final Random values = new Random(17);
    for (int i = 0; i < 50_000; i++) {
      builder.pushBack(values.nextInt());
    }
    final PersistentRelaxedVector<Integer> input =
        (PersistentRelaxedVector<Integer>) builder.freeze();
    VectorGeneratorDefault<PersistentRelaxedVector<Integer>> generator =
        new VectorGeneratorDefault<>();
    generator.addComponentGenerators(Collections.singletonList(new IntegerGenerator()));
    List<PersistentRelaxedVector<Integer>> candidates =
        generator.shrink(new SourceOfRandomness(new Random(1)), input);
    assertTrue("eager candidates: " + candidates.size(), candidates.size() <= 512);
    assertTrue(candidates.stream().anyMatch(candidate -> candidate.size() < input.size()));
    assertTrue(candidates.stream().anyMatch(candidate -> candidate.size() == input.size()));
  }

  @Test
  public void fixedSizeValueShrinkKeepsTheRelaxedBoundary() throws Exception {
    VectorGeneratorDefault<PersistentRelaxedVector<Integer>> generator =
        new VectorGeneratorDefault<>();
    generator.addComponentGenerators(Collections.singletonList(new IntegerGenerator()));
    generator.configure(getClass().getDeclaredField("fixedSize").getAnnotation(Size.class));
    PersistentRelaxedVector<Integer> original = slice();
    List<Integer> expected = new ArrayList<>(original);
    expected.set(WIDTH - 1, 0);
    boolean found = false;
    for (PersistentRelaxedVector<Integer> candidate :
        generator.shrink(new SourceOfRandomness(new Random(1)), original)) {
      assertEquals(SIZE, candidate.size());
      assertTrue(hasShortFirstChild(candidate));
      assertEquals(original.tail.length, candidate.tail.length);
      PersistentRelaxedVectorOccupancy.check(candidate);
      found |= expected.equals(candidate);
    }
    assertTrue("expected a shrink of the single nonzero value to zero", found);
    assertEquals(Integer.valueOf(64), original.get(WIDTH - 1));
  }
}
