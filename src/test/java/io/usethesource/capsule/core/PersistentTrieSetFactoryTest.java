/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Set;
import io.usethesource.capsule.generators.CollidableInteger;
import io.usethesource.capsule.generators.InstrumentedInteger;
import org.junit.Test;

public class PersistentTrieSetFactoryTest {

  @Test
  public void twoEqualMembersYieldASingletonWithTheFirstMember() {
    final CollidableInteger first = new CollidableInteger(1, 7);
    final CollidableInteger second = new CollidableInteger(1, 7);
    assertNotSame(first, second);

    assertSingleton(first, PersistentTrieSet.of(first, second));
    assertSingleton(first, Set.Immutable.of(first, second));
    assertSingleton(first, PersistentTrieSet.of(first, first));
    assertSingleton(first, PersistentTrieSet.<CollidableInteger>of(
        new CollidableInteger[]{first, second}));
  }

  @Test
  public void twoUnequalMembersWithTheSameHashRemainDistinct() {
    final CollidableInteger first = new CollidableInteger(1, 7);
    final CollidableInteger second = new CollidableInteger(2, 7);

    final Set.Immutable<CollidableInteger> pair = PersistentTrieSet.of(first, second);

    assertEquals(2, pair.size());
    assertEquals(first.hashCode() + second.hashCode(), pair.hashCode());
    assertSame(first, pair.get(first));
    assertSame(second, pair.get(second));
    assertEquals(PersistentTrieSet.of(second), pair.__remove(first));
  }

  @Test
  public void theSameMemberTwiceNeedsNoEqualsCall() {
    final InstrumentedInteger member = new InstrumentedInteger(1, 7);

    final Set.Immutable<InstrumentedInteger> set = PersistentTrieSet.of(member, member);

    assertEquals(1, set.size());
    assertEquals(0, member.equalsCalls());
    assertEquals(1, member.hashCodeCalls());
  }

  @Test
  public void membersWithUnequalHashCodesNeedNoEqualsCall() {
    final InstrumentedInteger first = new InstrumentedInteger(1, 7);
    final InstrumentedInteger second = new InstrumentedInteger(2, 8);

    final Set.Immutable<InstrumentedInteger> set = PersistentTrieSet.of(first, second);

    // Placing the two members asserts that they differ, which takes one call with -ea.
    final int assertionCalls = PersistentTrieSet.class.desiredAssertionStatus() ? 1 : 0;
    assertEquals(2, set.size());
    assertEquals(assertionCalls, first.equalsCalls() + second.equalsCalls());
    assertEquals(1, first.hashCodeCalls());
    assertEquals(1, second.hashCodeCalls());
  }

  @Test
  public void equalMembersAreHashedAtMostOnceAndComparedOnce() {
    final InstrumentedInteger first = new InstrumentedInteger(1, 7);
    final InstrumentedInteger second = first.copy();

    final Set.Immutable<InstrumentedInteger> set = PersistentTrieSet.of(first, second);

    assertEquals(1, set.size());
    assertSame(first, set.iterator().next());
    assertEquals(1, first.equalsCalls() + second.equalsCalls());
    assertEquals(1, first.hashCodeCalls());
    assertTrue(second.hashCodeCalls() <= 1);
  }

  private static void assertSingleton(final CollidableInteger expected,
      final Set.Immutable<CollidableInteger> set) {
    assertEquals(1, set.size());
    assertEquals(expected.hashCode(), set.hashCode());
    assertEquals(PersistentTrieSet.of(expected), set);
    assertSame(expected, set.get(expected));
    assertSame(expected, set.iterator().next());
    assertTrue(set.__remove(expected).isEmpty());
  }
}
