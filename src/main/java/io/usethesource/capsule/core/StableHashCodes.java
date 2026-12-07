/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import io.usethesource.capsule.StableHashCode;

/**
 * Decides which elements of {@link PersistentRelaxedVector} and which values of
 * {@link PersistentTrieMap} have stable hash codes. These collections cache their hash codes
 * only if all their elements or values have stable hash codes. The decision holds for a whole
 * class, except for these two classes. A vector or a map of these classes has a stable hash code
 * if all its elements or values have stable hash codes.
 */
final class StableHashCodes {

  private StableHashCodes() {}

  // hasStableHashCode matches these classes exactly, because BigInteger, BigDecimal and
  // PersistentTrieSet are not final. PersistentTrieSet qualifies because it fixes its hash code
  // at construction.
  private static final java.util.Set<Class<?>> STABLE_VALUE_CLASSES =
      java.util.Set.of(
          String.class,
          Boolean.class,
          Character.class,
          Byte.class,
          Short.class,
          Integer.class,
          Long.class,
          Float.class,
          Double.class,
          java.math.BigInteger.class,
          java.math.BigDecimal.class,
          java.util.UUID.class,
          java.time.Instant.class,
          java.time.Duration.class,
          java.time.Period.class,
          java.time.LocalDate.class,
          java.time.LocalTime.class,
          java.time.LocalDateTime.class,
          java.time.OffsetTime.class,
          java.time.OffsetDateTime.class,
          java.time.ZonedDateTime.class,
          java.time.ZoneOffset.class,
          java.time.Year.class,
          java.time.YearMonth.class,
          java.time.MonthDay.class,
          PersistentTrieSet.class);

  static boolean hasStableHashCode(Class<?> type) {
    if (StableHashCode.class.isAssignableFrom(type)
        || Enum.class.isAssignableFrom(type)
        || STABLE_VALUE_CLASSES.contains(type)) {
      return true;
    }
    // A class that overrides equals but not hashCode breaks the hashCode contract. Then equals
    // of two vectors or maps that cache their hash codes would return false where their
    // contents are equal.
    try {
      return type.getMethod("hashCode").getDeclaringClass() == Object.class
          && type.getMethod("equals", Object.class).getDeclaringClass() == Object.class;
    } catch (NoSuchMethodException | SecurityException | LinkageError e) {
      // getMethod loads the parameter and return types of all public methods of the class.
      return false;
    }
  }

  private static final ClassValue<Boolean> STABLE_HASH_CODE =
      new ClassValue<Boolean>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
          return hasStableHashCode(type);
        }
      };

  static boolean isStableClass(Class<?> type) {
    return STABLE_HASH_CODE.get(type);
  }

  static boolean isDecidedPerInstance(Class<?> type) {
    return type == PersistentRelaxedVector.class || type == PersistentTrieMap.class;
  }

  static boolean isStableInstance(Object value) {
    return value instanceof PersistentRelaxedVector
        ? ((PersistentRelaxedVector<?>) value).hasStableHashCode()
        : ((PersistentTrieMap<?, ?>) value).hasCachedHashCode();
  }
}
