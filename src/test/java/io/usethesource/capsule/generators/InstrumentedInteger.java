/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.generators;

/**
 * An integer with a chosen hash code that counts the calls of its {@link #hashCode()} and
 * {@link #equals(Object)} methods, and whose {@code hashCode} can be made to fail. Unlike
 * {@link CollidableInteger}, an instance has mutable state, so each test creates its own.
 */
public final class InstrumentedInteger {

  private final int value;
  private final int hash;
  private int hashCodeCalls;
  private int equalsCalls;
  private boolean failingHashCode;

  public InstrumentedInteger(final int value, final int hash) {
    this.value = value;
    this.hash = hash;
  }

  public int value() {
    return value;
  }

  /** Returns an equal but distinct instance with no recorded calls. */
  public InstrumentedInteger copy() {
    return new InstrumentedInteger(value, hash);
  }

  public int hashCodeCalls() {
    return hashCodeCalls;
  }

  public int equalsCalls() {
    return equalsCalls;
  }

  public void resetCalls() {
    hashCodeCalls = 0;
    equalsCalls = 0;
  }

  /** Makes {@code hashCode} throw a {@link HashCodeFailure}, or return normally again. */
  public void failHashCode(final boolean failing) {
    this.failingHashCode = failing;
  }

  @Override
  public int hashCode() {
    hashCodeCalls++;
    if (failingHashCode) {
      throw new HashCodeFailure(this);
    }
    return hash;
  }

  @Override
  public boolean equals(final Object other) {
    equalsCalls++;
    return other instanceof InstrumentedInteger && value == ((InstrumentedInteger) other).value;
  }

  @Override
  public String toString() {
    return String.format("%d [hashCode=%d]", value, hash);
  }

  /** The failure of {@code hashCode} after {@link #failHashCode(boolean) failHashCode(true)}. */
  public static final class HashCodeFailure extends RuntimeException {

    private static final long serialVersionUID = 1L;

    HashCodeFailure(final InstrumentedInteger source) {
      super("hashCode of " + source);
    }
  }
}
