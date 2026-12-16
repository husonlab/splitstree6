/*
 * TreeMutualRefinement.java Copyright (C) 2026 Daniel H. Huson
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
 *
 */

package splitstree6.algorithms.utils;

import jloda.graph.Node;
import jloda.phylo.PhyloTree;
import jloda.util.BitSetUtils;

import java.util.*;

/**
 * refines trees mutually: each tree that is not fully resolved gets the clusters of the other trees that fit into it.
 * <p>
 * A cluster of another tree fits into a tree if it is compatible with all clusters of the tree, that is, if it is the
 * union of two or more, and not all, children of one node. Where two clusters fit that do not fit together, the one
 * that occurs in more of the trees is taken, then the larger one, then the first in the order of
 * {@link BitSetUtils#compare}. The result does not depend on the order in which the trees are given, and applying
 * the method to its result changes nothing.
 * <p>
 * Trees on different taxa are compared on the taxa that both have. Below the lowest node of this tree that has all
 * of the other tree's cluster that this tree can have, a child is inside if the taxa that the other tree has of it
 * lie in the cluster, and outside if they do not; the inside children get a common parent, and with them the taxa
 * that the other tree does not have. This tree says that those belong to their child, the other tree says that the
 * child's other taxa belong to the cluster: any tree that agrees with both has the new cluster. A child of which
 * the other tree has no taxon stays where it is if no other tree at all has a taxon of it (then nothing is said
 * about it anywhere, and it costs nothing wherever it is); if some third tree has, the cluster is not used at this
 * node, as the other tree does not say on which side that child lies. For two trees the refinement cannot raise the
 * number of reticulations that a network of the two needs: that number is the one of the two trees restricted to
 * their shared taxa, and on those this is the refinement of two trees on the same taxa.
 * <p>
 * Until 11.2026 the method made one pass over the pairs of trees and refined a node only by the children of a node
 * with the same cluster in the other tree; its result depended on the order of the trees. Until 12.2026 a cluster
 * was used only if this tree had all its taxa and the other tree had all taxa below the node, so that trees that
 * lack taxa of each other stayed unresolved where they agree (ai/lab/2026-12-16_phylofusion-autumn-gap.md).
 * Daniel Huson, 4.2026
 */
public class TreeMutualRefinement {

	/**
	 * apply refinement and return list of modified trees
	 *
	 * @param trees0 input trees
	 * @return refined output trees, copies, in the order of the input
	 */
	public static List<PhyloTree> apply(List<PhyloTree> trees0) {
		var trees = new ArrayList<>(trees0.stream().map(PhyloTree::new).toList());
		// a cluster made here has, with the taxa carried along, more taxa than the cluster it was made from, and can
		// refine a third tree in turn: repeat until nothing changes, so that a second application changes nothing.
		// (For trees on the same taxa the first pass is all there is.)
		while (refine(trees) > 0) ;
		return trees;
	}

	/**
	 * one pass: each tree gets the clusters of the other trees, as they are at the start of the pass, that fit into it
	 *
	 * @param trees the trees, are modified
	 * @return the number of clusters added
	 */
	private static int refine(List<PhyloTree> trees) {
		// setup maps:
		var clusterNodeMaps = new ArrayList<Map<BitSet, Node>>();
		var nodeClusterMaps = new ArrayList<Map<Node, BitSet>>();
		var taxaOfTree = new ArrayList<BitSet>();
		for (var tree : trees) {
			var clusterNodeMap = new HashMap<BitSet, Node>();
			var nodeClusterMap = new HashMap<Node, BitSet>();
			tree.postorderTraversal(v -> {
				BitSet cluster;
				if (v.isLeaf()) {
					cluster = BitSetUtils.asBitSet(tree.getTaxon(v));
				} else {
					cluster = BitSetUtils.union(v.childrenStream().map(nodeClusterMap::get).toList());
				}
				clusterNodeMap.put(cluster, v);
				nodeClusterMap.put(v, cluster);
			});
			clusterNodeMaps.add(clusterNodeMap);
			nodeClusterMaps.add(nodeClusterMap);
			taxaOfTree.add(tree.getRoot() != null ? nodeClusterMap.get(tree.getRoot()) : new BitSet());
		}
		// the taxa that only one tree has: no other tree says anything about them
		var taxaOfThisTreeOnly = new ArrayList<BitSet>();
		for (var i = 0; i < trees.size(); i++) {
			var only = (BitSet) taxaOfTree.get(i).clone();
			for (var j = 0; j < trees.size(); j++) {
				if (j != i)
					only.andNot(taxaOfTree.get(j));
			}
			taxaOfThisTreeOnly.add(only);
		}

		// the clusters of the trees with two or more taxa, and the trees that have each
		var clusterTreesMap = new HashMap<BitSet, BitSet>();
		for (var i = 0; i < trees.size(); i++) {
			for (var cluster : clusterNodeMaps.get(i).keySet()) {
				if (cluster.cardinality() >= 2 && !cluster.equals(taxaOfTree.get(i)))
					clusterTreesMap.computeIfAbsent(cluster, k -> new BitSet()).set(i);
			}
		}
		// in the order in which they are tried: in more trees first, then larger, then a fixed order
		var candidates = new ArrayList<>(clusterTreesMap.keySet());
		candidates.sort((a, b) -> {
			var compare = -Integer.compare(clusterTreesMap.get(a).cardinality(), clusterTreesMap.get(b).cardinality());
			if (compare == 0)
				compare = -Integer.compare(a.cardinality(), b.cardinality());
			if (compare == 0)
				compare = BitSetUtils.compare(a, b);
			return compare;
		});

		var count = 0;
		for (var i = 0; i < trees.size(); i++) {
			var iTree = trees.get(i);
			if (iTree.getRoot() == null)
				continue;
			var iClusterNodeMap = clusterNodeMaps.get(i);
			var iNodeClusterMap = nodeClusterMaps.get(i);
			for (var cluster : candidates) {
				if (iClusterNodeMap.containsKey(cluster))
					continue;
				// the cluster, as far as this tree has its taxa
				var restricted = BitSetUtils.intersection(cluster, taxaOfTree.get(i));
				if (restricted.cardinality() < 2)
					continue;
				// the lowest node that has all those taxa below it
				var iV = iTree.getRoot();
				var descend = true;
				while (descend) {
					descend = false;
					for (var w : iV.children()) {
						if (BitSetUtils.contains(iNodeClusterMap.get(w), restricted)) {
							iV = w;
							descend = true;
							break;
						}
					}
				}
				// the children that go inside, as each tree that has the cluster sees it; where the trees that have it
				// differ in their taxa and so in what they give, the larger new cluster is taken, then a fixed order
				BitSet union = null;
				var sources = clusterTreesMap.get(cluster);
				for (var j = sources.nextSetBit(0); j >= 0; j = sources.nextSetBit(j + 1)) {
					var jUnion = new BitSet();
					var inside = 0;
					var outside = 0;
					var fits = true;
					for (var w : iV.children()) {
						var childCluster = iNodeClusterMap.get(w);
						var seen = BitSetUtils.intersection(childCluster, taxaOfTree.get(j)); // what tree j has of this child
						if (seen.isEmpty()) {
							// tree j does not say on which side this child lies. If no tree has any of its taxa but this
							// one, it can stay where it is; otherwise some third tree may say, and nothing is done here
							if (!BitSetUtils.contains(taxaOfThisTreeOnly.get(i), childCluster)) {
								fits = false;
								break;
							}
						} else if (BitSetUtils.contains(restricted, seen)) {
							inside++;
							jUnion.or(childCluster);
						} else if (seen.intersects(restricted)) {
							fits = false;
							break;
						} else
							outside++;
					}
					// with no child outside, tree j says nothing here that this tree does not say
					if (fits && inside >= 2 && outside >= 1
						&& (union == null || jUnion.cardinality() > union.cardinality() || (jUnion.cardinality() == union.cardinality() && BitSetUtils.compare(jUnion, union) < 0)))
						union = jUnion;
				}
				if (union == null)
					continue;
				var inside = new ArrayList<Node>();
				for (var w : iV.children()) {
					if (BitSetUtils.contains(union, iNodeClusterMap.get(w)))
						inside.add(w);
				}

				var refinementNode = iTree.newNode();
				iClusterNodeMap.put(union, refinementNode); // a set owned by this tree, not the one of the other tree
				iNodeClusterMap.put(refinementNode, union);
				var refinementEdge = iTree.newEdge(iV, refinementNode);
				if (iTree.hasEdgeWeights())
					iTree.setWeight(refinementEdge, 0.0);
				if (iTree.hasEdgeConfidences())
					iTree.setConfidence(refinementEdge, 0.0);
				for (var child : inside) {
					var oldInEdge = child.getFirstInEdge();
					var newInEdge = iTree.newEdge(refinementNode, child);
					if (iTree.hasEdgeWeights())
						iTree.setWeight(newInEdge, iTree.getWeight(oldInEdge));
					if (iTree.hasEdgeConfidences())
						iTree.setConfidence(newInEdge, iTree.getConfidence(oldInEdge));
					iTree.deleteEdge(oldInEdge);
				}
				count++;
			}
		}
		if (false) System.err.println("Mutual refinement: " + count);
		return count;
	}
}
