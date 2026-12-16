/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

class StaticConfiguration {
  static final int DEFAULT_TRIALS = 100;

  // After each insertion, most stepwise properties check every element inserted so far. A trial
  // can thus take time quadratic in its input size.
  static final int STEPWISE_TRIALS = 100;

  static final int MAX_SIZE = 5_000;
}
