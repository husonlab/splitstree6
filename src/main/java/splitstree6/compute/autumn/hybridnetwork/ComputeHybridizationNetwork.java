/*
 *  ComputeHybridizationNetwork.java Copyright (C) 2024 Daniel H. Huson
 *
 *  (Some files contain contributions from other authors, who are then mentioned separately.)
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package splitstree6.compute.autumn.hybridnetwork;


import splitstree6.utils.Warnings;
import jloda.graph.Graph;
import jloda.phylo.PhyloTree;
import jloda.util.*;
import jloda.util.progress.ProgressListener;
import org.apache.commons.collections4.map.LRUMap;
import splitstree6.compute.autumn.*;
import splitstree6.compute.autumn.hybridnumber.ComputeHybridNumber;
import splitstree6.data.TaxaBlock;
import splitstree6.utils.ProgressMover;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * computes minimal hybridization networks for two multifurcating trees
 * Daniel Huson, 4.2011
 */
public class ComputeHybridizationNetwork {
	private final static int LARGE = 10000;
	public static final boolean checking = false;
	public static boolean REPORT_TANGLE = false; // report the ambiguity module AM(h|k) of every subproblem on three or four taxa
	public boolean verbose = false;

	private int numberOfLookups = 0;

	private final LRUMap<String, Pair<Integer, Collection<Root>>> lookupTable = new LRUMap<>(1000000);

	private ProgressListener progress;
	private TaxaBlock allTaxa; // the taxa as relabeled by PreProcess, for REPORT_TANGLE

	// when set, non-tree-child networks are filtered out at each recursive step (see filterTreeChild / isTreeChild)
	private boolean treeChildOnly = false;

	// experimental: when set, a subproblem on three or four taxa whose ambiguity module AM(h|k), k>1, is known
	// (see Tangle) is not solved; instead one network is returned in which all its taxa hang below a
	// single node labeled with the module
	private boolean collapseTangles = false;

	/**
	 * computes the hybrid number for two multifurcating trees
	 *
	 * @return reduced trees
	 */
	public static PhyloTree[] apply(TaxaBlock taxaBlock, PhyloTree tree1, PhyloTree tree2, ProgressListener progress, Single<Integer> hybridizationNumber, boolean oneResultOnly) throws IOException {
		return apply(taxaBlock, tree1, tree2, progress, hybridizationNumber, oneResultOnly, false);
	}

	public static PhyloTree[] apply(TaxaBlock taxaBlock, PhyloTree tree1, PhyloTree tree2, ProgressListener progress, Single<Integer> hybridizationNumber, boolean oneResultOnly, boolean treeChildOnly) throws IOException {
		return apply(taxaBlock, tree1, tree2, progress, hybridizationNumber, oneResultOnly, treeChildOnly, false);
	}

	public static PhyloTree[] apply(TaxaBlock taxaBlock, PhyloTree tree1, PhyloTree tree2, ProgressListener progress, Single<Integer> hybridizationNumber, boolean oneResultOnly, boolean treeChildOnly, boolean collapseTangles) throws IOException {
		return apply(taxaBlock, tree1, tree2, ComputeHybridNumber.apply(tree1, tree2, progress), progress, hybridizationNumber, oneResultOnly, treeChildOnly, collapseTangles);
	}

	/**
	 * computes the networks, given a bound for the hybrid number. The bound saves work and does not decide the result:
	 * if the search finds that no network lies within it, the bound was too small, and the search is repeated with the
	 * bound raised by one. Until 12.2026 nothing was returned in that case
	 *
	 * @param upperBound the hybrid number of the two trees, or a number that is not smaller
	 */
	public static PhyloTree[] apply(TaxaBlock taxaBlock, PhyloTree tree1, PhyloTree tree2, int upperBound, ProgressListener progress, Single<Integer> hybridizationNumber, boolean oneResultOnly, boolean treeChildOnly, boolean collapseTangles) throws IOException {
		PhyloTree[] networks;
		while (true) {
			var computeHybridizationNetwork = new ComputeHybridizationNetwork();
			computeHybridizationNetwork.treeChildOnly = treeChildOnly;
			computeHybridizationNetwork.collapseTangles = collapseTangles;
			networks = computeHybridizationNetwork.run(tree1, tree2, upperBound, hybridizationNumber, progress, oneResultOnly);
			// the number that the search returns does not depend on the tree-child filter, so this is not the case in
			// which networks were found and none of them is tree-child
			if (hybridizationNumber.get() < LARGE || upperBound >= taxaBlock.getNtax())
				break;
			System.err.println("Autumn: no network with at most " + upperBound + " reticulations, the bound for the hybrid number was too small; searching again with " + (upperBound + 1));
			upperBound++;
		}

		var label2taxonId = new HashMap<String, Integer>();
		for (var t = 1; t <= taxaBlock.getNtax(); t++) {
			label2taxonId.put(taxaBlock.getLabel(t), t);
		}

		var n = 0;
		for (var tree : networks) {
			tree.setName("H" + (++n));
			var seen = new HashSet<String>();
			for (var v : tree.nodes()) {
				var label = tree.getLabel(v);
				if (label != null && v.getOutDegree() == 0) {
					if (seen.contains(label))
						Warnings.show("Tree " + tree.getName() + ": Multiple occurrence of leaf label: " + label);
					else
						seen.add(label);
					var id = label2taxonId.get(label);
					if (id == null)
						System.err.println("Label not found: " + label);
					else
						tree.addTaxon(v, id);
				}
			}
		}
		return networks;
	}

	/**
	 * run the algorithm
	 *
	 * @return reduced trees
	 */
	private PhyloTree[] run(PhyloTree tree1, PhyloTree tree2, int upperBound, Single<Integer> hybridizationNumber, ProgressListener progress, boolean oneResultOnly) throws IOException {
		this.progress = progress;
		var startTime = System.currentTimeMillis();
		verbose = ProgramProperties.get("verbose-HL", false);
		allTaxa = new TaxaBlock();
		var roots = PreProcess.apply(tree1, tree2, allTaxa);
		var root1 = roots.getFirst();
		var root2 = roots.getSecond();

		if (root1.getOutDegree() == 1 && root1.getFirstOutEdge().getTarget().getOutDegree() > 0) {
			var tmp = (Root) root1.getFirstOutEdge().getTarget();
			root1.deleteNode();
			root1 = tmp;
		}

		if (root2.getOutDegree() == 1 && root2.getFirstOutEdge().getTarget().getOutDegree() > 0) {
			var tmp = (Root) root2.getFirstOutEdge().getTarget();
			root2.deleteNode();
			root2 = tmp;
		}

		var onlyTree1 = Cluster.setminus(root1.getTaxa(), root2.getTaxa());
		var onlyTree2 = Cluster.setminus(root2.getTaxa(), root1.getTaxa());

		if (root1.getTaxa().cardinality() == onlyTree1.cardinality())
			throw new IOException("None of the taxa in second tree are contained in first tree");
		if (root2.getTaxa().cardinality() == onlyTree2.cardinality())
			throw new IOException("None of the taxa in first tree are contained in second tree");


		if (onlyTree1.cardinality() > 0) {
			if (verbose)
				System.err.println("Killing all taxa only present in first tree: " + onlyTree1.cardinality());
			for (var t : BitSetUtils.members(onlyTree1)) {
				RemoveTaxon.apply(root1, 1, t);
			}
		}

		if (onlyTree2.cardinality() > 0) {
			if (verbose)
				System.err.println("Killing all taxa only present in second tree: " + onlyTree2.cardinality());
			for (var t : BitSetUtils.members(onlyTree2)) {
				RemoveTaxon.apply(root2, 2, t);
			}
		}


		// run the refine algorithm
		if (verbose)
			System.err.println("Computing common refinement of both trees");
		Refine.apply(root1, root2);

		if (tree1.getRoot() == null || tree2.getRoot() == null) {
			throw new IOException("Can't compute hybridization networks, at least one of the trees is empty or unrooted");
		}

		// we maintain both trees in lexicographic order for ease of comparison
		root1.reorderSubTree();
		root2.reorderSubTree();

		System.err.println("Computing hybridization networks using Autumn algorithm");
		this.progress.setTasks("Computing hybridization networks", "(Unknown how long this will really take)");
		var result = new TreeSet<>(new NetworkComparator());
		int h;
		try (var progressMover = new ProgressMover(progress)) {
			h = computeRec(root1, root2, false, getAllAliveTaxa(root1, root2), upperBound, result, ">", oneResultOnly);
			fixOrdering(result);
		}

		if (false) {
			var maafs = MAAFUtils.computeAllMAAFs(result);
			System.err.println("MAAFs before:");
			for (Root root : maafs) {
				System.err.println(root.toStringNetworkFull());
			}
		}
		int numberOfDuplicatesRemoved = MAAFUtils.removeDuplicateMAAFs(result, false);
		if (numberOfDuplicatesRemoved > 0)
			System.err.println("MAAF duplicates removed: " + numberOfDuplicatesRemoved);
		if (false) {
			var maafs = MAAFUtils.computeAllMAAFs(result);
			System.err.println("MAAFs after:");
			for (var root : maafs) {
				System.err.println(root.toStringNetworkFull());
			}
		}

		fixOrdering(result);

		BitSet missingTaxa = Cluster.union(onlyTree1, onlyTree2);
		if (missingTaxa.cardinality() > 0) {
			if (verbose)
				System.err.println("Reattaching killed taxa: " + missingTaxa.cardinality());
			for (var r : result) {
				for (var t : BitSetUtils.members(missingTaxa)) {
					RemoveTaxon.unapply(r, t);
				}
			}
		}

		if (collapseTangles && result.size() > 1) {
			// a network that shows a site as one explicit reticulation is subsumed by one that shows it as a tangle node,
			// so keep only the networks with the fewest explicit reticulations
			var minReticulations = result.stream().mapToInt(ComputeHybridizationNetwork::countReticulations).min().orElse(0);
			var before = result.size();
			result.removeIf(root -> countReticulations(root) > minReticulations);
			if (result.size() < before)
				System.err.println("Networks subsumed by collapsed tangles removed: " + (before - result.size()));
		}

		// final safety net: the top-level networks are assembled here (not via cacheComputeRec), and killed taxa
		// have just been reattached, so re-apply the tree-child filter to the complete networks
		filterTreeChild(result);

		System.err.println("Hybridization number: " + h);
		hybridizationNumber.set(h);
		System.err.println("Total networks: " + result.size());
		if (verbose)
			System.err.println("Time: " + ((System.currentTimeMillis() - startTime) / 1000) + " secs");

		if (verbose)
			System.err.println("(Size lookup table: " + lookupTable.size() + ", number of times used: " + numberOfLookups + ")");
		lookupTable.clear();
		System.gc();

		if (false) {
			System.err.println("Networks:");
			for (var root : result) {
				System.err.println(root.toStringNetworkFull());
			}
		}

		var list = PostProcess.apply(result.toArray(new Root[0]), allTaxa, false);
		return list.toArray(new PhyloTree[0]);
	}

	/**
	 * this is called between recursive calls of the algorithm to cache networks already computed
	 *
	 * @return cached networks or newly computed networks
	 */
	private int cacheComputeRec(Root root1, Root root2, boolean isReduced, BitSet candidateHybrids, int k, Collection<Root> totalResults, String depth, boolean oneNetworkOnly) throws IOException {
		if (true) // use caching
		{
			var key = root1.toStringTree() + root2.toStringTree() + (candidateHybrids != null ? StringUtils.toString(candidateHybrids) : "");
			var cachedResults = lookupTable.get(key);
			if (cachedResults != null) {
				totalResults.addAll(cachedResults.getSecond());

				if (cachedResults.getFirst() <= k) {
					numberOfLookups++;
					totalResults.addAll(cachedResults.getSecond());
					return cachedResults.getFirst();
				}

				return cachedResults.getFirst();
			} else {
				var newResults = new TreeSet<>(new NetworkComparator());
				var h = computeRec(root1, root2, isReduced, candidateHybrids, k, newResults, depth, oneNetworkOnly);

				filterTreeChild(newResults); // honor optionTreeChildOnly at each recursive step

				if (h > 0)
					lookupTable.put(key, new Pair<>(h, newResults));
				totalResults.addAll(newResults);
				return h;
			}
		} else {
			return computeRec(root1, root2, isReduced, candidateHybrids, k, totalResults, depth, oneNetworkOnly);
		}
	}

	/**
	 * recursively compute the hybrid number
	 *
	 * @param isReduced @return hybrid number
	 */
	private int computeRec(Root root1, Root root2, boolean isReduced, BitSet candidateHybridsOriginal, int k, Collection<Root> totalResults, String depth, boolean oneResultOnly) throws IOException {
		if (verbose) {
			System.err.println(depth + "---------- ComputeRec:");
			System.err.println(depth + "Tree1: " + root1.toStringFullTreeX());
			System.err.println(depth + "Tree2: " + root2.toStringFullTreeX());
		}

		progress.checkForCancel();

		// root1.reorderSubTree();
		//  root2.reorderSubTree();
		if (checking) {
			root1.checkTree();
			root2.checkTree();
			if (!root2.getTaxa().equals(root1.getTaxa()))
				throw new RuntimeException("Unequal taxon sets: X=" + StringUtils.toString(root1.getTaxa()) + " vs " + StringUtils.toString(root2.getTaxa()));
		}

		if (REPORT_TANGLE || collapseTangles) {
			var n = root1.getTaxa().cardinality();
			if ((n == 3 || n == 4) && root2.getTaxa().cardinality() == n) {
				var leaf2label = Tangle.labelLeaves(root1, root2);
				var key = (leaf2label != null ? Tangle.key(root1, root2) : null);
				var module = (key != null ? Tangle.lookup(List.of(key.split(" \\|\\| "))) : null);
				if (collapseTangles && module != null && module.h() >= 1 && module.k() > 1) {
					var network = createTangleNetwork(root1, root2, module);
					if (verbose || REPORT_TANGLE)
						System.err.println(depth + "Tangle " + module.tangleLabel() + " replaces subproblem: " + key + " -> " + network.toStringNetworkFull() + "\n" + depth + "  tree1: " + root1.toStringNetworkFull() + "\n" + depth + "  tree2: " + root2.toStringNetworkFull());
					totalResults.add(network);
					return module.h();
				}
				if (REPORT_TANGLE) {
				var buf = new StringBuilder();
				buf.append(depth).append("TANGLE on ").append(n).append(" taxa: ");
				buf.append(key != null ? key : root1.toStringTreeSparse() + " || " + root2.toStringTreeSparse());
				buf.append(" -> ").append(module != null ? module : (key != null && Tangle.hasMultifurcation(key) ? "multifurcating, not in table" : "not in table"));
				if (leaf2label != null) {
					for (var entry : leaf2label.entrySet()) {
						buf.append(" ").append(entry.getValue()).append("=");
						buf.append(entry.getKey().stream().mapToObj(t -> allTaxa != null && t <= allTaxa.getNtax() ? allTaxa.getLabel(t) : String.valueOf(t)).collect(Collectors.joining(",", "{", "}")));
					}
				}
				System.err.println(buf);
				}
			}
		}

		if (!isReduced) {
			// 1. try to perform a subtree reduction:
			{
				final var placeHolderTaxon = new Single<Integer>();
				var reducedSubtreePairs = new LinkedList<Pair<Root, Root>>();

				switch (SubtreeReduction.apply(root1, root2, reducedSubtreePairs, placeHolderTaxon)) {
					case ISOMORPHIC:
						var isomorphicTree = MergeIsomorphicInducedTrees.apply(root1, root2);
						if (verbose) {
							System.err.println(depth + "Trees are isomorphic");
							System.err.println(depth + "Isomorphic tree: " + (isomorphicTree != null ? isomorphicTree.toStringFullTreeX() : "null"));
						}
						totalResults.add(isomorphicTree);
						return 0; // two trees are isomorphic, no hybrid node needed
					case REDUCED:  // a reduction was performed, cannot maintain lexicographical ordering in removal loop below
						var subTrees = new LinkedList<Root>();
						for (Pair<Root, Root> pair : reducedSubtreePairs) {
							subTrees.add(MergeIsomorphicInducedTrees.apply(pair.getFirst(), pair.getSecond()));
						}
						if (verbose) {
							System.err.println(depth + "Trees are reducible:");
							System.err.println(depth + "Tree1-reduced: " + root1.toStringFullTreeX());
							System.err.println(depth + "Tree2-reduced: " + root2.toStringFullTreeX());
							for (var root : subTrees) {
								System.err.println(depth + "Merged reduced subtree: " + root.toStringFullTreeX());
							}
						}

						BitSet candidateHybrids;
						if (false)
							candidateHybrids = getAllAliveTaxa(root1, root2);  // need to reconsider all possible hybrids
						else {
							candidateHybrids = (BitSet) candidateHybridsOriginal.clone();
							candidateHybrids.set(placeHolderTaxon.get(), true);
						}

						var currentResults = new TreeSet<>(new NetworkComparator());

						var h = cacheComputeRec(root1, root2, false, candidateHybrids, k, currentResults, depth + " >", oneResultOnly);
						var merged = MergeNetworks.apply(currentResults, subTrees, oneResultOnly);
						if (verbose) {
							for (var r : merged) {
								System.err.println(depth + "Result-merged: " + r.toStringNetworkFull());
							}
						}
						totalResults.addAll(fixOrdering(merged));
						return h;
					case IRREDUCIBLE:
						if (verbose)
							System.err.println(depth + "Trees are subtree-irreducible");
						break;
				}
			}

			// 2. try to perform a cluster reduction:
			{
				final var placeHolderTaxon = new Single<Integer>();
				var clusterTrees = ClusterReduction.apply(root1, root2, placeHolderTaxon);

				if (clusterTrees != null) {
					var resultBottomPair = new TreeSet<>(new NetworkComparator());
					var h = cacheComputeRec(clusterTrees.getFirst(), clusterTrees.getSecond(), true, candidateHybridsOriginal, k, resultBottomPair, depth + " >", oneResultOnly);

					// for the top pair, we should reconsider the place holder in the top pair as a possible place holder
					var candidateHybrids = (BitSet) candidateHybridsOriginal.clone();

					candidateHybrids.set(placeHolderTaxon.get(), true);

					var resultTopPair = new TreeSet<>(new NetworkComparator());
					h += cacheComputeRec(root1, root2, false, candidateHybrids, k - h, resultTopPair, depth + " >", oneResultOnly);

					var currentResults = new TreeSet<>(new NetworkComparator());

					for (var r : resultBottomPair) {
						currentResults.addAll(MergeNetworks.apply(resultTopPair, List.of(r), oneResultOnly));
					}
					if (verbose) {
						System.err.println(depth + "Cluster reduction applied::");
						System.err.println(depth + "Tree1-reduced: " + root1.toStringFullTreeX());
						System.err.println(depth + "Tree2-reduced: " + root2.toStringFullTreeX());
						System.err.println(depth + "Subtree-1:     " + clusterTrees.getFirst().toStringFullTreeX());
						System.err.println(depth + "Subtree-2:     " + clusterTrees.getSecond().toStringFullTreeX());

						for (var r : resultBottomPair) {
							System.err.println(depth + "Results for reduced-trees: " + r.toStringNetworkFull());
						}

						for (var r : resultTopPair) {
							System.err.println(depth + "Results for sub-trees: " + r.toStringNetworkFull());
						}

						for (var r : currentResults) {
							System.err.println(depth + "Merged cluster-reduced networks: " + r.toStringNetworkFull());
						}
					}
					totalResults.addAll(currentResults);
					clusterTrees.getFirst().deleteSubTree();
					clusterTrees.getSecond().deleteSubTree();

					return h;
				}
			}
		} else {
			if (verbose)
				System.err.println(depth + "Trees are already reduced");
		}

		if (k <= 0) // 1, if only interested in number or in finding only one network, 0 else
			return LARGE;

		var hBest = LARGE;
		var leaves1 = getAllAliveLeaves(root1);

        /*
        if (leaves1.size() <= 2) // try 2 rather than one...
        {
            totalResults.add(MergeNetworks.update(root1,root2)); // todo: this needs to be fixed
            return 0;
        }
        */

		for (var leaf2remove : leaves1) {
			var taxa2remove = leaf2remove.getTaxa();
			if (taxa2remove.cardinality() != 1)
				throw new IOException(depth + "Leaf taxa size: " + taxa2remove.cardinality());

			var hybridTaxon = taxa2remove.nextSetBit(0);

			if (candidateHybridsOriginal.get(hybridTaxon)) {
				if (verbose) {
					System.err.println(depth + "Removing: " + hybridTaxon);
					System.err.println(depth + "candidateHybrids: " + StringUtils.toString(candidateHybridsOriginal));
					System.err.println(depth + "Tree1: " + root1.toStringFullTreeX());
					System.err.println(depth + "Tree2: " + root2.toStringFullTreeX());
				}

				var root1x = root1.copySubNetwork();
				var root2x = root2.copySubNetwork();
				RemoveTaxon.apply(root1x, 1, hybridTaxon);
				RemoveTaxon.apply(root2x, 2, hybridTaxon);    // now we keep removed taxa as separate sets

				if (verbose) {
					System.err.println(depth + "Tree1-x: " + root1x.toStringFullTreeX());
					System.err.println(depth + "Tree2-x: " + root2x.toStringFullTreeX());
				}

				Refine.apply(root1x, root2x);

				if (verbose) {
					System.err.println(depth + "Tree1-x-refined: " + root1x.toStringFullTreeX());
					System.err.println(depth + "Tree2-x-refined: " + root2x.toStringFullTreeX());
				}

				Collection<Root> currentResults = new TreeSet<>(new NetworkComparator());
				candidateHybridsOriginal.set(hybridTaxon, false);

				var h = cacheComputeRec(root1x, root2x, false, candidateHybridsOriginal, k - 1, currentResults, depth + " >", oneResultOnly) + 1;
				candidateHybridsOriginal.set(hybridTaxon, true);

				if (h < k)
					k = h;

				// System.err.println("Subproblem with " + Basic.toString(taxa2remove) + " removed, h=" + h);

				if (h < hBest && h <= k) {
					hBest = h;
					totalResults.clear();
				}
				if (h == hBest && h <= k) {
					if (verbose) {
						for (Root r : currentResults) {
							System.err.println(depth + "Result: " + r.toStringNetworkFull());
						}
					}

					// add the hybrid node:
					currentResults = copyAll(currentResults);
					AddHybridNode.apply(currentResults, hybridTaxon);
					totalResults.addAll(fixOrdering(currentResults));
				}
				root1x.deleteSubTree();
				root2x.deleteSubTree();
			}
		}
		return hBest;
	}

	/**
	 * the network that stands in for a subproblem whose ambiguity module AM(h|k) is known: the subproblem is collapsed
	 * into a tangle node labeled (h,k)-tangle. The alive leaves of the subproblem are grouped by the clusters that both
	 * input trees share (a cherry common to both trees is one unit of the tangle, even if ghost leaves inside it
	 * prevented its reduction), and the node at which the trees disagree is the one labeled. Taxa removed above this
	 * level are carried along
	 * as in any result network: every ghost subtree (a subtree without alive taxa, keeping its removed taxa and
	 * the tree id on the in-edge of each ghost leaf) of either input tree is attached below a parent node placed
	 * above the tangle node, so that AddHybridNode can re-attach the removed taxa there, with both parents at
	 * that parent node. The tangle node itself keeps exactly the units of the subproblem as its children.
	 * The tangle node always sits below a separate root node: when a result is merged into a parent network, the
	 * children of its root are attached to an existing node, and the root itself (with its label) is dropped.
	 *
	 * @return network
	 */
	private Root createTangleNetwork(Root root1, Root root2, Tangle module) {
		var removedTaxa = (BitSet) root1.getRemovedTaxa().clone();
		removedTaxa.or(root2.getRemovedTaxa());

		var result = new Root(new Graph());
		result.setTaxa(root1.getTaxa());
		result.setRemovedTaxa(removedTaxa);

		var moduleNode = result.newNode();
		moduleNode.setTaxa(root1.getTaxa());

		Root top; // the node that carries the ghost subtrees: a parent above the tangle node, if there are any
		if (hasGhostSubtrees(root1) || hasGhostSubtrees(root2)) {
			top = result.newNode();
			top.setTaxa(root1.getTaxa());
			top.setRemovedTaxa(removedTaxa); // the removed taxa sit below this node, not below the tangle node
			top.newEdge(top, moduleNode);
			attachGhostSubtrees(root1, top);
			attachGhostSubtrees(root2, top);
		} else
			top = moduleNode;
		var f = result.newEdge(result, top);
		if (root1.getOutDegree() == 1)
			f.setInfo(root1.getFirstOutEdge().getInfo());

		// the clusters shared by both trees, largest first, so that each cluster can be attached to the smallest
		// shared cluster that contains it, or else to the tangle node
		var sharedClusters = new ArrayList<>(collectAliveClusters(root1));
		sharedClusters.retainAll(collectAliveClusters(root2));
		sharedClusters.remove(root1.getTaxa());
		sharedClusters.sort(Comparator.comparingInt((BitSet c) -> c.cardinality()).reversed());
		var cluster2node = new HashMap<BitSet, Root>();
		for (var cluster : sharedClusters) {
			var w = moduleNode.newNode();
			w.setTaxa(cluster);
			cluster2node.put(cluster, w);
		}
		var clusters = new LinkedHashSet<>(sharedClusters); // the alive leaves are shared clusters, too, but make sure
		for (var leaf : getAllAliveLeaves(root1))
			clusters.add(leaf.getTaxa());
		for (var cluster : clusters) {
			var parent = moduleNode;
			for (var other : sharedClusters) { // sorted by decreasing size, the last one that contains cluster is the smallest
				if (other != cluster && other.cardinality() > cluster.cardinality() && BitSetUtils.contains(other, cluster))
					parent = cluster2node.get(other);
			}
			var w = cluster2node.get(cluster);
			if (w == null) {
				w = moduleNode.newNode();
				w.setTaxa(cluster);
			}
			parent.newEdge(parent, w);
		}
		// the module label goes on the node where the two trees disagree: the one shared cluster whose units they
		// group differently, which has at least three children; the nodes above it are shared structure
		var conflictNode = moduleNode;
		for (var w : cluster2node.values()) {
			if (w.getOutDegree() > conflictNode.getOutDegree())
				conflictNode = w;
		}
		conflictNode.setLabel(module.tangleLabel());
		return result;
	}

	/**
	 * the clusters of alive taxa below all nodes of the tree, including the leaves and the root
	 */
	private static Set<BitSet> collectAliveClusters(Root root) {
		var clusters = new HashSet<BitSet>();
		for (var v : root.getAllNodesBelow()) {
			if (((Root) v).getTaxa().cardinality() > 0)
				clusters.add(((Root) v).getTaxa());
		}
		return clusters;
	}

	/**
	 * does the tree below v contain a subtree without alive taxa?
	 */
	private static boolean hasGhostSubtrees(Root v) {
		for (var e : v.outEdges()) {
			var w = (Root) e.getTarget();
			if (w.getTaxa().isEmpty() || (w.getOutDegree() > 0 && hasGhostSubtrees(w)))
				return true;
		}
		return false;
	}

	/**
	 * copies every maximal subtree without alive taxa below v as a child of the target node
	 */
	private static void attachGhostSubtrees(Root v, Root target) {
		for (var e : v.outEdges()) {
			var w = (Root) e.getTarget();
			if (w.getTaxa().isEmpty()) {
				var f = target.newEdge(target, target.addNetwork(w));
				f.setInfo(e.getInfo());
			} else if (w.getOutDegree() > 0)
				attachGhostSubtrees(w, target);
		}
	}

	/**
	 * the number of reticulation nodes in a network
	 */
	static int countReticulations(Root root) {
		return (int) root.getAllNodesBelow().stream().filter(v -> v.getInDegree() > 1).count();
	}

	/**
	 * get all alive leaves below the given root
	 *
	 * @return leaves
	 */
	private List<Root> getAllAliveLeaves(Root root) {
		var leaves = new LinkedList<Root>();
		if (root.getTaxa().cardinality() > 0) {
			if (root.getOutDegree() == 0)
				leaves.add(root);
			else {
				var queue = new LinkedList<Root>();
				queue.add(root);
				while (!queue.isEmpty()) {
					root = queue.poll();
					for (var e : root.outEdges()) {
						var w = (Root) e.getTarget();
						if (w.getTaxa().cardinality() > 0) {
							if (w.getOutDegree() == 0)
								leaves.add(w);
							else
								queue.add(w);
						}
					}
				}
			}
		}
		return leaves;
	}

	/**
	 * gets all alive taxa. Checks that both trees have the same set of alive taxa
	 *
	 * @return all alive taxa
	 */
	public BitSet getAllAliveTaxa(Root root1, Root root2) throws IOException {
		if (!root1.getTaxa().equals(root2.getTaxa()))
			throw new IOException("Trees have different sets of alive taxa: " + StringUtils.toString(root1.getTaxa()) + " vs "
								  + StringUtils.toString(root2.getTaxa()));
		return (BitSet) root1.getTaxa().clone();
	}

	/**
	 * reorder the children in all networks
	 */
	private Collection<Root> fixOrdering(Collection<Root> networks) {
		for (var root : networks) {
			// if (verbose)
			//    System.err.println("Orig ordering: " + root.toStringNetworkFull());
			root.reorderNetwork();
			// if (verbose)
			//     System.err.println("New ordering: " + root.toStringNetworkFull());
		}
		return networks;
	}

	private static Collection<Root> copyAll(Collection<Root> list) {
		var copy = new TreeSet<>(new NetworkComparator());
		for (var r : list) {
			copy.add(r.copySubNetwork());
		}
		return copy;
	}

	/**
	 * if optionTreeChildOnly is set, remove from the given collection all networks that are not tree-child
	 */
	private void filterTreeChild(Collection<Root> networks) {
		if (treeChildOnly)
			networks.removeIf(root -> !isTreeChild(root));
	}

	/**
	 * does the network have the tree-child property, i.e., does every internal (non-leaf) node have at least one
	 * child that is a tree node (in-degree &lt;= 1)? Reticulations are the nodes of in-degree &gt;= 2. Suppressible
	 * degree-2 nodes (in-degree &lt;= 1 and out-degree 1) are looked through, so that the test matches the network
	 * obtained once such nodes have been contracted (as happens in post-processing).
	 *
	 * @return true if the network is tree-child
	 */
	private static boolean isTreeChild(Root root) {
		var nodes = root.getAllNodesBelow();
		nodes.add(root);
		for (var node : nodes) {
			var v = (Root) node;
			if (v.getOutDegree() == 0)
				continue; // leaf
			if (v.getInDegree() <= 1 && v.getOutDegree() == 1)
				continue; // suppressible degree-2 node: contracted away, imposes no constraint
			var hasTreeChild = false;
			for (var e : v.outEdges()) {
				if (effectiveChild((Root) e.getTarget()).getInDegree() <= 1) {
					hasTreeChild = true;
					break;
				}
			}
			if (!hasTreeChild)
				return false;
		}
		return true;
	}

	/**
	 * follows a chain of suppressible degree-2 nodes (in-degree &lt;= 1 and out-degree 1) to the first node that
	 * survives contraction
	 */
	private static Root effectiveChild(Root w) {
		while (w.getInDegree() <= 1 && w.getOutDegree() == 1)
			w = (Root) w.getFirstOutEdge().getTarget();
		return w;
	}
}
