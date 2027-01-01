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
package com.graphhopper.jsprit.core.algorithm.box;

import com.graphhopper.jsprit.core.algorithm.VehicleRoutingAlgorithm;
import com.graphhopper.jsprit.core.algorithm.listener.IterationStartsListener;
import com.graphhopper.jsprit.core.problem.Location;
import com.graphhopper.jsprit.core.problem.VehicleRoutingProblem;
import com.graphhopper.jsprit.core.problem.job.Service;
import com.graphhopper.jsprit.core.problem.solution.VehicleRoutingProblemSolution;
import com.graphhopper.jsprit.core.problem.vehicle.VehicleImpl;
import com.graphhopper.jsprit.core.problem.vehicle.VehicleTypeImpl;
import com.graphhopper.jsprit.core.util.Solutions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Executor lifecycle")
class ExecutorLifecycleTest {

    private static VehicleRoutingProblem problem(int jobs) {
        Random random = new Random(1);
        VehicleTypeImpl type = VehicleTypeImpl.Builder.newInstance("type").addCapacityDimension(0, 20).build();
        VehicleRoutingProblem.Builder builder = VehicleRoutingProblem.Builder.newInstance()
            .addVehicle(VehicleImpl.Builder.newInstance("vehicle").setStartLocation(Location.newInstance(0, 0)).setType(type).build());
        for (int i = 0; i < jobs; i++) {
            builder.addJob(Service.Builder.newInstance("job" + i).addSizeDimension(0, 1)
                .setLocation(Location.newInstance(random.nextInt(50), random.nextInt(50))).build());
        }
        return builder.build();
    }

    private static VehicleRoutingAlgorithm algorithm(VehicleRoutingProblem vrp, int threads, int iterations) {
        return Jsprit.Builder.newInstance(vrp)
            .setProperty(Jsprit.Parameter.THREADS, String.valueOf(threads))
            .setProperty(Jsprit.Parameter.ITERATIONS, String.valueOf(iterations))
            .buildAlgorithm();
    }

    @Test
    @DisplayName("searchSolutions can be called again when the algorithm created its own executor")
    void searchSolutionsCanBeCalledTwice() {
        VehicleRoutingAlgorithm algorithm = algorithm(problem(12), 2, 5);

        VehicleRoutingProblemSolution first = Solutions.bestOf(algorithm.searchSolutions());
        VehicleRoutingProblemSolution second = Solutions.bestOf(algorithm.searchSolutions());

        assertNotNull(first);
        assertNotNull(second);
        assertFalse(second.getRoutes().isEmpty());
    }

    @Test
    @DisplayName("a failed search still releases the executor, and the algorithm can run afterwards")
    void failedSearchReleasesTheExecutorAndAllowsAnotherRun() {
        VehicleRoutingAlgorithm algorithm = algorithm(problem(12), 2, 5);
        boolean[] fail = {true};
        algorithm.addListener((IterationStartsListener) (iteration, problem, solutions) -> {
            if (fail[0]) throw new IllegalStateException("listener failed");
        });

        assertThrows(IllegalStateException.class, algorithm::searchSolutions);

        fail[0] = false;
        VehicleRoutingProblemSolution solution = Solutions.bestOf(algorithm.searchSolutions());
        assertNotNull(solution);
        assertFalse(solution.getRoutes().isEmpty());
    }

    @Test
    @DisplayName("an algorithm that is built and never run does not keep its problem alive")
    void unusedAlgorithmDoesNotRetainTheProblem() {
        List<WeakReference<VehicleRoutingProblem>> problems = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            problems.add(buildAndDrop());
        }

        for (int i = 0; i < 8 && problems.stream().anyMatch(reference -> reference.get() != null); i++) {
            System.gc();
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail("interrupted while waiting for garbage collection");
            }
        }

        assertEquals(0, problems.stream().filter(reference -> reference.get() != null).count(),
            "problems of algorithms that were never run should be collectible");
    }

    private static WeakReference<VehicleRoutingProblem> buildAndDrop() {
        VehicleRoutingProblem vrp = problem(8);
        algorithm(vrp, 2, 1);
        return new WeakReference<>(vrp);
    }

    @Test
    @DisplayName("an executor supplied by the caller is left running")
    void callerExecutorIsLeftRunning() {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            VehicleRoutingProblem vrp = problem(8);
            VehicleRoutingAlgorithm algorithm = Jsprit.Builder.newInstance(vrp)
                .setExecutorService(executor, 2)
                .setProperty(Jsprit.Parameter.ITERATIONS, "3")
                .buildAlgorithm();

            algorithm.searchSolutions();
            algorithm.searchSolutions();

            assertFalse(executor.isShutdown());
        } finally {
            executor.shutdownNow();
        }
    }

}
