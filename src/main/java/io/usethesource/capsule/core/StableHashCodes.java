/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import io.usethesource.capsule.StableHashCode;

final class StableHashCodes {

  private StableHashCodes() {}

  // hasStableHashCode matches these classes exactly, because BigInteger, BigDecimal and the trie
  // classes are not final. The trie classes qualify because they fix their hash code at
  // construction.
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
          PersistentTrieSet.class,
          PersistentTrieMap.class);

  static boolean hasStableHashCode(Class<?> type) {
    if (StableHashCode.class.isAssignableFrom(type)
        || Enum.class.isAssignableFrom(type)
        || STABLE_VALUE_CLASSES.contains(type)) {
      return true;
    }
    // A class that overrides equals but not hashCode breaks the hashCode contract. Then equals
    // of two hashed vectors would return false where their elements are equal.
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
}
