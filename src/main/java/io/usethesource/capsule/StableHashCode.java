/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import io.usethesource.capsule.annotation.Experimental;

/**
 * Marks a class whose {@link Object#hashCode()} returns the same value for the whole life of each
 * instance. The promise holds for every subclass too.
 *
 * <p>Capsule collections can cache hash codes that they compute from the hash codes of marked
 * elements. If the hash code of a marked element changes, the hash code of a collection that holds
 * it can be stale. Then {@code equals} can return {@code false} for two collections with equal
 * elements.
 *
 * <p>The marker does not constrain {@code equals}, apart from the contract of {@link
 * Object#hashCode()}: equal objects have equal hash codes.
 *
 * <p>The API is {@link Experimental} and may change without notice.
 */
@Experimental
public interface StableHashCode {}
