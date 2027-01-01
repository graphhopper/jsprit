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
package com.graphhopper.jsprit.core.algorithm;

import com.graphhopper.jsprit.core.algorithm.SearchStrategy.DiscoveredSolution;
import com.graphhopper.jsprit.core.algorithm.listener.*;
import com.graphhopper.jsprit.core.algorithm.listener.events.*;
import com.graphhopper.jsprit.core.algorithm.termination.PrematureAlgorithmTermination;
import com.graphhopper.jsprit.core.problem.VehicleRoutingProblem;
import com.graphhopper.jsprit.core.problem.job.Job;
import com.graphhopper.jsprit.core.problem.solution.SolutionCostCalculator;
import com.graphhopper.jsprit.core.problem.solution.VehicleRoutingProblemSolution;
import com.graphhopper.jsprit.core.problem.solution.route.VehicleRoute;
import com.graphhopper.jsprit.core.problem.solution.route.activity.TourActivity;
import com.graphhopper.jsprit.core.problem.solution.spec.SolutionSpec;
import com.graphhopper.jsprit.core.problem.solution.spec.SolutionSpecMaterializer;
import com.graphhopper.jsprit.core.util.Solutions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;


/**
 * Algorithm that solves a {@link VehicleRoutingProblem}.
 *
 * @author stefan schroeder
 */
public class VehicleRoutingAlgorithm {

    private static class TerminationManager implements PrematureAlgorithmTermination {

        private Collection<PrematureAlgorithmTermination> terminationCriteria = new ArrayList<>();

        void addTermination(PrematureAlgorithmTermination termination) {
            terminationCriteria.add(termination);
        }

        @Override
        public boolean isPrematureBreak(DiscoveredSolution discoveredSolution) {
            for (PrematureAlgorithmTermination termination : terminationCriteria) {
                if (termination.isPrematureBreak(discoveredSolution))
                    return true;
            }
            return false;
        }
    }

    private static class Counter {
        private final String name;
        private long counter = 0;
        private long nextCounter = 1;
        private static final Logger log = LoggerFactory.getLogger(Counter.class);

        public Counter(final String name) {
            this.name = name;
        }

        public void incCounter() {
            long i = ++counter;
            long n = nextCounter;
            if (i >= n) {
                nextCounter = n * 2;
                log.info(this.name + n);
            }
        }

        public void reset() {
            counter = 0;
            nextCounter = 1;
        }
    }

    private final static Logger logger = LoggerFactory.getLogger(VehicleRoutingAlgorithm.class);

    private final Counter counter = new Counter("iterations ");

    private final VehicleRoutingProblem problem;

    private final SearchStrategyManager searchStrategyManager;

    private final VehicleRoutingAlgorithmListeners algoListeners = new VehicleRoutingAlgorithmListeners();

    private final Collection<AlgorithmEventListener> eventListeners = new ArrayList<>();

    private final Collection<VehicleRoutingProblemSolution> initialSolutions;

    private int maxIterations = 100;

    private TerminationManager terminationManager = new TerminationManager();

    private VehicleRoutingProblemSolution bestEver = null;

    private final SolutionCostCalculator objectiveFunction;

    public VehicleRoutingAlgorithm(VehicleRoutingProblem problem, SearchStrategyManager searchStrategyManager) {
        super();
        this.problem = problem;
        this.searchStrategyManager = searchStrategyManager;
        initialSolutions = new ArrayList<>();
        objectiveFunction = null;
    }

    public VehicleRoutingAlgorithm(VehicleRoutingProblem problem, Collection<VehicleRoutingProblemSolution> initialSolutions, SearchStrategyManager searchStrategyManager) {
        super();
        this.problem = problem;
        this.searchStrategyManager = searchStrategyManager;
        this.initialSolutions = initialSolutions;
        objectiveFunction = null;
    }

    public VehicleRoutingAlgorithm(VehicleRoutingProblem problem, SearchStrategyManager searchStrategyManager, SolutionCostCalculator objectiveFunction) {
        super();
        this.problem = problem;
        this.searchStrategyManager = searchStrategyManager;
        initialSolutions = new ArrayList<>();
        this.objectiveFunction = objectiveFunction;
    }

  /**
   * Adds solution to the collection of initial solutions.
   *
   * This method may lead to errors if tour activities in the solution are different to the
   * ones in the VRP (including differences in indexing)
   *
   * @param solution the solution to be added
   */
  public void addInitialSolution(VehicleRoutingProblemSolution solution) {
        solution = VehicleRoutingProblemSolution.copyOf(solution);
        verifyAndAdaptSolution(solution);
        initialSolutions.add(solution);
    }

    /**
     * Adds a solution spec as an initial solution.
     * <p>
     * The spec will be materialized into a solution using the VRP's vehicles and jobs.
     * This is the preferred way to provide an initial solution as it avoids issues
     * with activity indexing and object references.
     * <p>
     * Unlike locked routes set via {@code VRP.Builder.setInitialRouteSpecs()}, this
     * initial solution is fully optimizable - jobs can be moved between routes freely.
     *
     * @param spec the solution specification
     * @throws IllegalArgumentException if the spec references missing vehicles or jobs
     */
    public void addInitialSolution(SolutionSpec spec) {
        SolutionSpecMaterializer materializer = new SolutionSpecMaterializer(problem);
        VehicleRoutingProblemSolution solution = materializer.materialize(spec);
        addInitialSolution(solution);
    }

    private void verifyAndAdaptSolution(VehicleRoutingProblemSolution solution) {
        Set<Job> jobsNotInSolution = new HashSet<>(problem.getJobs().values());
        jobsNotInSolution.removeAll(solution.getUnassignedJobs());
        for (VehicleRoute route : solution.getRoutes()) {
            jobsNotInSolution.removeAll(route.getTourActivities().getJobs());
            if (problem.getVehicleIndex(route.getVehicle()) == 0 || problem.getVehicleIndex(route.getVehicle()) == -1)
                throw new IllegalStateException("vehicle used in initial solution has no index. probably a vehicle is used that has not been added to the " +
                    " the VehicleRoutingProblem. only use vehicles that have already been added to the problem.");
            for (TourActivity act : route.getActivities()) {
                if (act.getIndex() == 0)
                    throw new IllegalStateException("act in initial solution has no index. activities are created and associated to their job in VehicleRoutingProblem\n." +
                        " thus if you build vehicle-routes use the jobActivityFactory from vehicle routing problem like that \n" +
                        " VehicleRoute.Builder.newInstance(knownVehicle).setJobActivityFactory(vrp.getJobActivityFactory).addService(..)....build() \n" +
                        " then the activities that are created to build the route are identical to the ones used in VehicleRoutingProblem");
            }
        }
        solution.getUnassignedJobs().addAll(jobsNotInSolution);
        solution.setCost(getObjectiveFunction().getCosts(solution));
    }

    /**
     * Sets premature termination and overrides existing termination criteria. If existing ones should not be
     * overridden use <code>.addTerminationCriterion(...)</code>.
     *
     * @param prematureAlgorithmTermination the termination criterion
     */
    public void setPrematureAlgorithmTermination(PrematureAlgorithmTermination prematureAlgorithmTermination) {
        terminationManager = new TerminationManager();
        terminationManager.addTermination(prematureAlgorithmTermination);
    }

    /**
     * Adds a termination criterion to the collection of already specified termination criteria. If one
     * of the termination criteria is fulfilled, the algorithm terminates prematurely.
     *
     * @param terminationCriterion the termination criterion
     */
    public void addTerminationCriterion(PrematureAlgorithmTermination terminationCriterion) {
        terminationManager.addTermination(terminationCriterion);
    }

    /**
     * Gets the {@link SearchStrategyManager}.
     *
     * @return SearchStrategyManager
     */
    public SearchStrategyManager getSearchStrategyManager() {
        return searchStrategyManager;
    }

    /**
     * Runs the vehicle routing algorithm and returns a number of generated solutions.
     * <p>
     * <p>The algorithm runs as long as it is specified in nuOfIterations and prematureBreak. In each iteration it selects a searchStrategy according
     * to searchStrategyManager and runs the strategy to improve solutions.
     * <p>Note that clients are allowed to observe/listen the algorithm. See {@link com.graphhopper.jsprit.core.algorithm.listener.VehicleRoutingAlgorithmListener} and its according listeners.
     *
     * @return Collection<VehicleRoutingProblemSolution> the solutions
     * @see {@link SearchStrategyManager}, {@link com.graphhopper.jsprit.core.algorithm.listener.VehicleRoutingAlgorithmListener}, {@link com.graphhopper.jsprit.core.algorithm.listener.AlgorithmStartsListener}, {@link com.graphhopper.jsprit.core.algorithm.listener.AlgorithmEndsListener}, {@link com.graphhopper.jsprit.core.algorithm.listener.IterationStartsListener}, {@link com.graphhopper.jsprit.core.algorithm.listener.IterationEndsListener}
     */
    public Collection<VehicleRoutingProblemSolution> searchSolutions() {
        try {
            return searchSolutionsNow();
        } finally {
            algoListeners.algorithmTerminated();
        }
    }

    private Collection<VehicleRoutingProblemSolution> searchSolutionsNow() {
        logger.info("algorithm starts: [maxIterations={}]", maxIterations);
        double now = System.currentTimeMillis();
        int noIterationsThisAlgoIsRunning = maxIterations;
        counter.reset();
        Collection<VehicleRoutingProblemSolution> solutions = new ArrayList<>(initialSolutions);
        algorithmStarts(problem, solutions);
        bestEver = Solutions.bestOf(solutions);
        if (logger.isTraceEnabled()) log(solutions);
        logger.info("iterations start");
        for (int i = 0; i < maxIterations; i++) {
            int iteration = i + 1;
            double previousBestCost = bestEver != null ? bestEver.getCost() : Double.MAX_VALUE;
            iterationStarts(iteration, problem, solutions);
            if (hasEventListeners()) {
                emit(new IterationStarted(iteration, System.currentTimeMillis(), previousBestCost));
            }
            logger.debug("start iteration: {}", i);
            counter.incCounter();
            SearchStrategy strategy = searchStrategyManager.getRandomStrategy();
            // Emit strategy selected event before the strategy runs
            if (hasEventListeners()) {
                emit(new StrategySelected(iteration, System.currentTimeMillis(), strategy.getId()));
            }
            DiscoveredSolution discoveredSolution = strategy.run(problem, solutions);

            // Emit strategy executed event after the strategy runs with the dynamic strategy ID
            if (hasEventListeners() && discoveredSolution != null) {
                emit(new StrategyExecuted(iteration, System.currentTimeMillis(), discoveredSolution.getStrategyId()));
            }

            if (logger.isTraceEnabled()) log(discoveredSolution);
            double oldBestCost = bestEver != null ? bestEver.getCost() : Double.MAX_VALUE;
            VehicleRoutingProblemSolution oldBestSolution = bestEver; // Capture before update
            memorizeIfBestEver(discoveredSolution);
            boolean isNewBest = bestEver != null && bestEver.getCost() < oldBestCost;
            double newSolutionCost = discoveredSolution != null ? discoveredSolution.getSolution().getCost() : Double.MAX_VALUE;
            boolean accepted = discoveredSolution != null && discoveredSolution.isAccepted();

            // Emit acceptance decision event
            if (hasEventListeners() && discoveredSolution != null) {
                double threshold = strategy.getSolutionAcceptor().getCurrentThreshold();
                Map<String, Double> oldBreakdown = null;
                Map<String, Double> newBreakdown = null;
                if (objectiveFunction != null) {
                    if (oldBestSolution != null) {
                        oldBreakdown = objectiveFunction.getCostBreakdown(oldBestSolution);
                    }
                    newBreakdown = objectiveFunction.getCostBreakdown(discoveredSolution.getSolution());
                }
                emit(new AcceptanceDecision(iteration, System.currentTimeMillis(), oldBestCost, newSolutionCost,
                        accepted, strategy.getId(), isNewBest, threshold, oldBreakdown, newBreakdown));
            }

            selectedStrategy(discoveredSolution, problem, solutions);
            if (terminationManager.isPrematureBreak(discoveredSolution)) {
                logger.info("premature algorithm termination at iteration {}", iteration);
                noIterationsThisAlgoIsRunning = iteration;
                if (hasEventListeners()) {
                    double currentBestCost = bestEver != null ? bestEver.getCost() : Double.MAX_VALUE;
                    emit(new IterationCompleted(iteration, System.currentTimeMillis(), newSolutionCost, currentBestCost, accepted, strategy.getId()));
                }
                break;
            }
            if (hasEventListeners()) {
                double currentBestCost = bestEver != null ? bestEver.getCost() : Double.MAX_VALUE;
                emit(new IterationCompleted(iteration, System.currentTimeMillis(), newSolutionCost, currentBestCost, accepted, strategy.getId()));
            }
            iterationEnds(iteration, problem, solutions);
        }
        logger.info("iterations end at {} iterations", noIterationsThisAlgoIsRunning);
        addBestEver(solutions);
        algorithmEnds(problem, solutions);
        logger.info("took {} seconds", ((System.currentTimeMillis() - now) / 1000.0));
        return solutions;
    }

    private void addBestEver(Collection<VehicleRoutingProblemSolution> solutions) {
        if (bestEver != null) solutions.add(bestEver);
    }

    private void log(Collection<VehicleRoutingProblemSolution> solutions) {
        for (VehicleRoutingProblemSolution sol : solutions) {
            log(sol);
        }
    }

    private void log(VehicleRoutingProblemSolution solution) {
        logger.trace("solution costs: {}", solution.getCost());
        for (VehicleRoute r : solution.getRoutes()) {
            StringBuilder b = new StringBuilder();
            b.append(r.getVehicle().getId()).append(" : ").append("[ ");
            for (TourActivity act : r.getActivities()) {
                if (act instanceof TourActivity.JobActivity) {
                    b.append(((TourActivity.JobActivity) act).getJob().getId()).append(" ");
                }
            }
            b.append("]");
            logger.trace(b.toString());
        }
        StringBuilder b = new StringBuilder();
        b.append("unassigned : [ ");
        for (Job j : solution.getUnassignedJobs()) {
            b.append(j.getId()).append(" ");
        }
        b.append("]");
        logger.trace(b.toString());
    }

    private void log(DiscoveredSolution discoveredSolution) {
        logger.trace("discovered solution: {}", discoveredSolution);
        log(discoveredSolution.getSolution());
    }

    private void memorizeIfBestEver(DiscoveredSolution discoveredSolution) {
        if (discoveredSolution == null) return;
        if (bestEver == null) {
            bestEver = discoveredSolution.getSolution();
        } else if (discoveredSolution.getSolution().getCost() < bestEver.getCost()) {
            bestEver = discoveredSolution.getSolution();
        }
    }

    private void selectedStrategy(DiscoveredSolution discoveredSolution, VehicleRoutingProblem problem, Collection<VehicleRoutingProblemSolution> solutions) {
        algoListeners.selectedStrategy(discoveredSolution, problem, solutions);
    }

    private void algorithmEnds(VehicleRoutingProblem problem, Collection<VehicleRoutingProblemSolution> solutions) {
        algoListeners.algorithmEnds(problem, solutions);
    }

    public VehicleRoutingAlgorithmListeners getAlgorithmListeners() {
        return algoListeners;
    }

    public void addListener(VehicleRoutingAlgorithmListener l) {
        algoListeners.addListener(l);
        if (l instanceof SearchStrategyListener) {
            searchStrategyManager.addSearchStrategyListener((SearchStrategyListener) l);
        }
        if (l instanceof SearchStrategyModuleListener) {
            searchStrategyManager.addSearchStrategyModuleListener((SearchStrategyModuleListener) l);
        }
    }

    /**
     * Adds an event listener for receiving algorithm events.
     *
     * <p>Event listeners provide a unified way to observe all aspects of the
     * algorithm's execution, including iteration lifecycle, ruin/recreate phases,
     * and acceptance decisions.</p>
     *
     * @param listener the event listener to add
     */
    public void addEventListener(AlgorithmEventListener listener) {
        eventListeners.add(listener);
    }

    /**
     * Removes an event listener.
     *
     * @param listener the event listener to remove
     */
    public void removeEventListener(AlgorithmEventListener listener) {
        eventListeners.remove(listener);
    }

    /**
     * Emits an event to all registered event listeners.
     *
     * <p>This method is intended for internal use by the algorithm and its
     * components. It has minimal overhead when no listeners are registered.</p>
     *
     * @param event the event to emit
     */
    public void emit(AlgorithmEvent event) {
        if (eventListeners.isEmpty()) return;
        for (AlgorithmEventListener listener : eventListeners) {
            listener.onEvent(event);
        }
    }

    /**
     * Returns whether any event listeners are registered.
     *
     * <p>This can be used to avoid creating event objects when no listeners
     * are registered, minimizing performance overhead.</p>
     *
     * @return true if at least one event listener is registered
     */
    public boolean hasEventListeners() {
        return !eventListeners.isEmpty();
    }

    private void iterationEnds(int i, VehicleRoutingProblem problem, Collection<VehicleRoutingProblemSolution> solutions) {
        algoListeners.iterationEnds(i, problem, solutions);
    }

    private void iterationStarts(int i, VehicleRoutingProblem problem, Collection<VehicleRoutingProblemSolution> solutions) {
        algoListeners.iterationStarts(i, problem, solutions);
    }

    private void algorithmStarts(VehicleRoutingProblem problem, Collection<VehicleRoutingProblemSolution> solutions) {
        algoListeners.algorithmStarts(problem, this, solutions);
    }

    /**
     * Sets max number of iterations.
     *
     * @param maxIterations max number of iteration the algorithm runs
     */
    public void setMaxIterations(int maxIterations) {
        this.maxIterations = maxIterations;
        logger.debug("set maxIterations to {}", this.maxIterations);
    }

    /**
     * Gets max number of iterations.
     *
     * @return max number of iterations
     */
    public int getMaxIterations() {
        return maxIterations;
    }

    public SolutionCostCalculator getObjectiveFunction(){
        return objectiveFunction;
    }

}
