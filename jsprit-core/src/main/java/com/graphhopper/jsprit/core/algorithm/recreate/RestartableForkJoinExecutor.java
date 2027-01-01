/*
 * Licensed to GraphHopper GmbH under one or more contributor
 * license agreements. See the NOTICE file distributed with this work for
 * additional information regarding copyright ownership.
 *
 * GraphHopper GmbH licenses this file to you under the Apache License,
 * Version 2.0 (the "License"); you may not use this file except in
 * compliance with the License. You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.graphhopper.jsprit.core.algorithm.recreate;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Executor that hands the insertion strategies a stable {@link ExecutorService} while the underlying
 * {@link ForkJoinPool} can be shut down and created again. The strategies and {@link ParallelInsertionScan}
 * keep this reference, so a second {@code searchSolutions()} call can run after the pool of the previous
 * call has been shut down.
 * <p>
 * {@link #invokeAll} and the other task methods delegate to the current pool. {@link ForkJoinPool#invokeAll}
 * runs the tasks on the pool even when the caller is already one of its workers; the default
 * {@link AbstractExecutorService} implementation would deadlock in that situation.
 */
public final class RestartableForkJoinExecutor extends AbstractExecutorService {

    private final int parallelism;

    private volatile ForkJoinPool pool;

    public RestartableForkJoinExecutor(int parallelism) {
        if (parallelism < 1) throw new IllegalArgumentException("parallelism must be at least 1, got " + parallelism);
        this.parallelism = parallelism;
        this.pool = new ForkJoinPool(parallelism);
    }

    /** The pool currently in use. {@link ParallelInsertionScan} submits its range tasks to this pool. */
    public ForkJoinPool pool() {
        ForkJoinPool current = pool;
        if (current == null || current.isShutdown()) {
            throw new RejectedExecutionException("executor is shut down");
        }
        return current;
    }

    /** Creates a new pool if the previous one has been shut down. A pool that is still running is kept. */
    public synchronized void ensureRunning() {
        if (pool == null || pool.isShutdown()) {
            pool = new ForkJoinPool(parallelism);
        }
    }

    @Override
    public void execute(Runnable command) {
        pool().execute(command);
    }

    @Override
    public <T> Future<T> submit(Callable<T> task) {
        return pool().submit(task);
    }

    @Override
    public Future<?> submit(Runnable task) {
        return pool().submit(task);
    }

    @Override
    public <T> Future<T> submit(Runnable task, T result) {
        return pool().submit(task, result);
    }

    @Override
    public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks) throws InterruptedException {
        return pool().invokeAll(tasks);
    }

    @Override
    public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) throws InterruptedException {
        return pool().invokeAll(tasks, timeout, unit);
    }

    @Override
    public <T> T invokeAny(Collection<? extends Callable<T>> tasks) throws InterruptedException, ExecutionException {
        return pool().invokeAny(tasks);
    }

    @Override
    public <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) throws InterruptedException, ExecutionException, TimeoutException {
        return pool().invokeAny(tasks, timeout, unit);
    }

    @Override
    public synchronized void shutdown() {
        ForkJoinPool current = pool;
        if (current != null) current.shutdown();
    }

    @Override
    public synchronized List<Runnable> shutdownNow() {
        ForkJoinPool current = pool;
        if (current == null) return List.of();
        return current.shutdownNow();
    }

    @Override
    public boolean isShutdown() {
        ForkJoinPool current = pool;
        return current == null || current.isShutdown();
    }

    @Override
    public boolean isTerminated() {
        ForkJoinPool current = pool;
        return current == null || current.isTerminated();
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        ForkJoinPool current = pool;
        return current == null || current.awaitTermination(timeout, unit);
    }

}
