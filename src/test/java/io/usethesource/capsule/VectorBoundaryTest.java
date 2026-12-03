/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.util.ListIterator;
import org.junit.Test;

public class VectorBoundaryTest {
  private static final int BLOCK_SIZE = 1024;

  // Self-concatenation shares the interior; never materialise the resulting list.
  private static Vector.Immutable<Integer> repeatBlock(boolean prepend) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < BLOCK_SIZE; i++) {
      vector = prepend ? vector.pushFront(i) : vector.pushBack(i);
    }
    for (int i = 0; i < 20; i++) {
      vector = vector.concatenate(vector);
    }
    return vector;
  }

  @Test
  public void navigateTallTree() {
    Vector.Immutable<Integer> vector = repeatBlock(true);
    assertEquals(1 << 30, vector.size());
    for (int index :
        new int[] {
          8,
          BLOCK_SIZE,
          vector.size() / 2 - 1,
          vector.size() / 2,
          vector.size() - 2,
          vector.size() - 1
        }) {
      Integer expected = BLOCK_SIZE - 1 - index % BLOCK_SIZE;
      assertEquals(expected, vector.get(index));
      ListIterator<Integer> cursor = vector.listIterator(index);
      assertEquals(expected, cursor.next());
      assertEquals(expected, cursor.previous());
      assertEquals(expected, vector.take(index + 1).get(index));
      assertEquals(expected, vector.drop(index).get(0));
    }
    assertEquals(1015, vector.pushFront(-1).get(9).intValue());
    assertEquals(-1, vector.concatenate(Vector.Immutable.of(-1)).get(vector.size()).intValue());
    Vector.Immutable<Integer> updated = vector.update(8, -1);
    Vector.Transient<Integer> builder = updated.asTransient();
    assertEquals(-1, builder.get(8).intValue());
    builder.update(8, -2);
    assertEquals(-2, builder.freeze().get(8).intValue());
    assertEquals(-1, updated.get(8).intValue());
    assertEquals(1015, vector.get(8).intValue());
  }

  @Test
  public void rejectConcatBeyondIntCapacity() {
    Vector.Immutable<Integer> half = repeatBlock(false);
    assertThrows(ArithmeticException.class, () -> half.concatenate(half));
  }

  @Test
  public void rejectGrowthAtMaximumSizeWithoutChangingBuilder() {
    Vector.Immutable<Integer> half = repeatBlock(false);
    Vector.Immutable<Integer> max = half.concatenate(half.take(half.size() - 1));
    int last = Integer.MAX_VALUE - 1;
    assertEquals(Integer.MAX_VALUE, max.size());
    assertThrows(ArithmeticException.class, () -> max.pushFront(-1));
    assertThrows(ArithmeticException.class, () -> max.pushBack(-1));
    assertThrows(ArithmeticException.class, () -> max.insertAt(8, -1));

    Vector.Transient<Integer> builder = max.asTransient();
    assertThrows(ArithmeticException.class, () -> builder.pushBack(-1));
    assertThrows(ArithmeticException.class, () -> builder.pushFront(-1));
    assertThrows(ArithmeticException.class, () -> builder.insertAt(8, -1));
    assertEquals(Integer.MAX_VALUE, builder.size());
    assertEquals(1022, builder.get(last).intValue());
    builder.delete(last);
    builder.pushBack(-1);
    assertEquals(-1, builder.freeze().get(last).intValue());
    assertEquals(1022, max.get(last).intValue());
  }
}
