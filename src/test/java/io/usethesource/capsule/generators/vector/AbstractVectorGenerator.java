/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.generators.vector;

import static com.pholser.junit.quickcheck.internal.Ranges.Type.INTEGRAL;
import static com.pholser.junit.quickcheck.internal.Ranges.checkRange;

import com.pholser.junit.quickcheck.generator.ComponentizedGenerator;
import com.pholser.junit.quickcheck.generator.GenerationStatus;
import com.pholser.junit.quickcheck.generator.Generator;
import com.pholser.junit.quickcheck.generator.Size;
import com.pholser.junit.quickcheck.random.SourceOfRandomness;
import io.usethesource.capsule.Vector;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public abstract class AbstractVectorGenerator<T extends Vector.Immutable>
    extends ComponentizedGenerator<T> {

  private Class<T> target;
  private Size sizeRange;
  // QuickCheck queues all candidates for all arguments before applying its shrink-attempt limit.
  private static final int SPLICES_PER_WIDTH = 8;
  private static final int VALUE_REGIONS = 64;
  private static final int SHRINKS_PER_VALUE = 4;
  private static final int SMALL_CHUNK = 65;
  private static final int LARGE_CHUNK = 600;

  public AbstractVectorGenerator(Class<T> target) {
    super(target);
    this.target = target;
  }

  public void configure(Size size) {
    this.sizeRange = size;
    checkRange(INTEGRAL, size.min(), size.max());
  }

  protected final int size(SourceOfRandomness random, GenerationStatus status) {
    return sizeRange != null ? random.nextInt(sizeRange.min(), sizeRange.max()) : status.size();
  }

  protected T empty() {
    try {
      final Method persistentSetOfEmpty = target.getMethod("of");
      return (T) persistentSetOfEmpty.invoke(null);
    } catch (NoSuchMethodException
        | SecurityException
        | IllegalAccessException
        | IllegalArgumentException
        | InvocationTargetException e) {
      throw new RuntimeException();
    }
  }

  @Override
  public int numberOfNeededComponents() {
    return 1;
  }

  @Override
  public T generate(SourceOfRandomness random, GenerationStatus status) {
    final int size = size(random, status);
    if (size == 0) {
      return empty();
    }
    // Three construction strategies, so that every property sees dense and relaxed inputs:
    //   • dense — pushBack only (full leaves; an overflowing row splits under a Relaxed parent).
    //   • slicing — drop, deletes and take (a head, Relaxed nodes, partial leaves and a tail).
    //   • chunk-concat — chunks concatenated (Relaxed nodes; partial leaves beside large chunks).
    final double choice = random.nextDouble(0.0, 1.0);
    if (choice < 0.30) {
      return generateDense(random, status, size);
    } else if (choice < 0.60) {
      return generateViaSlicing(random, status, size);
    } else {
      return generateViaConcat(random, status, size);
    }
  }

  private T generateDense(SourceOfRandomness random, GenerationStatus status, int size) {
    T items = empty();
    for (int i = 0; i < size; i++) {
      Object item = componentGenerators().get(0).generate(random, status);
      items = (T) items.pushBack(item);
    }
    return items;
  }

  private T generateViaSlicing(SourceOfRandomness random, GenerationStatus status, int size) {
    // Drop the front padding. Split the remaining excess between random deletes and a final
    // cut, so both cuts can reach the tree.
    final int padBound = Math.min(size, 64) + 1;
    final int frontPad = random.nextInt(0, padBound);
    final int backPad = random.nextInt(0, padBound);
    final T base = generateDense(random, status, frontPad + size + backPad);
    T result = (T) base.drop(frontPad);
    final int deletions = random.nextInt(0, backPad);
    for (int i = 0; i < deletions; i++) {
      result = (T) result.delete(random.nextInt(0, result.size() - 1));
    }
    return (T) result.take(size);
  }

  private T generateViaConcat(SourceOfRandomness random, GenerationStatus status, int size) {
    // Most chunks hold 1..65 elements; one chunk in four holds 1..600. Concatenation repacks an
    // operand of up to 256 elements into full leaves, so only larger chunks leave partial leaves.
    T result = empty();
    int remaining = size;
    while (remaining > 0) {
      final int bound = random.nextInt(0, 3) == 0 ? LARGE_CHUNK : SMALL_CHUNK;
      final int chunkSize = Math.min(random.nextInt(1, bound), remaining);
      result = (T) result.concatenate(generateDense(random, status, chunkSize));
      remaining -= chunkSize;
    }
    return result;
  }

  @Override
  public List<T> doShrink(SourceOfRandomness random, T larger) {
    final int size = larger.size();
    final List<T> shrinks = new ArrayList<>();
    final int min = sizeRange == null ? 0 : sizeRange.min();
    final int max = sizeRange == null ? Integer.MAX_VALUE : sizeRange.max();

    // Trim edges first: these keep untouched subtrees. Removing an interior chunk may
    // rebalance the join, but can preserve a failure that needs both ends of the vector.
    for (int width = size - min; width > 0; width /= 2) {
      final int kept = size - width;
      if (kept > max) {
        break;
      }
      shrinks.add((T) larger.take(kept));
      if (kept > 0) {
        shrinks.add((T) larger.drop(width));
      }
      final int slots = (kept - 1) / width;
      final int samples = Math.min(slots, SPLICES_PER_WIDTH);
      for (int i = 0; i < samples; i++) {
        final int slot = 1 + (int) ((long) i * (slots - 1) / Math.max(1, samples - 1));
        final int start = slot * width;
        shrinks.add((T) larger.take(start).concatenate(larger.drop(start + width)));
      }
    }

    // Change one value without changing the failing vector's shape or tree/tail split.
    if (min <= size && size <= max) {
      final Generator<?> generator = componentGenerators().get(0);
      final int regions = Math.min(size, VALUE_REGIONS);
      for (int region = 0; region < regions; region++) {
        final int from = (int) ((long) region * size / regions);
        final int to = (int) ((long) (region + 1) * size / regions);
        int index = random.nextInt(from, to - 1);
        // Look for a shrinkable value even when most of this region is already minimal.
        for (int visited = 0; visited < to - from; visited++) {
          final Object item = larger.get(index);
          int added = 0;
          if (generator.canShrink(item)) {
            for (Object smaller : generator.shrink(random, item)) {
              if (!Objects.equals(item, smaller)) {
                shrinks.add((T) larger.update(index, smaller));
                if (++added == SHRINKS_PER_VALUE) {
                  break;
                }
              }
            }
          }
          if (added != 0) {
            break;
          }
          if (++index == to) {
            index = from;
          }
        }
      }
    }
    return shrinks;
  }
}
