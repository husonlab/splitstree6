/*
 *  FastScore.java Copyright (C) 2026 Daniel H. Huson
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

package splitstree6.compute.phylofusion;

import jloda.graph.Node;
import jloda.phylo.PhyloTree;
import jloda.util.BitSetUtils;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * the hybridization number that a taxon ordering gives, for binary trees that all have the same taxa
 * <p>
 * The search for an ordering spends nearly all of its time scoring orderings. For binary trees on the same taxa every
 * sequence is a sequence of single taxa, so the score can be computed on int arrays, without building sequence
 * objects or a network, and only the length of each aligned sequence is needed. Most of the gain comes from the cache:
 * swapping two taxa of an ordering leaves the sequences of most taxa as they were, so that well over 99% of the
 * alignments asked for have been computed before.
 * <p>
 * The number returned is the one that PhyloFusionAlgorithm.evaluate returns, and this must stay so, because the
 * network is then built by HyperSequenceAligner: sequences are handed over in the same order, aligned with the same
 * costs and the same choice among equally good alignments, and merged in the same order. A change to the rules of
 * one must be made in the other. PhyloFusionAlgorithmTest.fastScoreAgrees compares the two.
 * Daniel Huson, 12.2026
 */
public class FastScore {
	private static final long MAX_CACHED_TAXA = 8_000_000; // about 100 MB with array headers; far above what a run on 200 taxa keeps

	private final int[][][] children; // per tree, per node in postorder: the children
	private final int[][] leafTaxon; // per tree, per node in postorder: the taxon, or 0
	private final int maxTaxon;
	private final int nTaxa;

	private final ConcurrentHashMap<Key, Integer> cache = new ConcurrentHashMap<>(); // sequences of one taxon to aligned length
	private final AtomicLong cachedTaxa = new AtomicLong();

	private record Key(int[][] sequences) {
		@Override
		public boolean equals(Object other) {
			return other instanceof Key that && Arrays.deepEquals(sequences, that.sequences);
		}

		@Override
		public int hashCode() {
			return Arrays.deepHashCode(sequences);
		}
	}

	/**
	 * @param trees   the trees, each with a root of out-degree one
	 * @param allTaxa the taxa of all trees
	 * @return the scorer, or null, if some tree is not binary below its root or lacks a taxon
	 */
	public static FastScore create(List<PhyloTree> trees, BitSet allTaxa) {
		for (var tree : trees) {
			if (tree.getRoot().getOutDegree() != 1 || !BitSetUtils.asBitSet(tree.getTaxa()).equals(allTaxa))
				return null;
			for (var v : tree.nodes()) {
				if (v.isLeaf() ? tree.getTaxon(v) <= 0 : (v != tree.getRoot() && v.getOutDegree() != 2))
					return null;
			}
		}
		return new FastScore(trees, allTaxa);
	}

	private FastScore(List<PhyloTree> trees, BitSet allTaxa) {
		nTaxa = allTaxa.cardinality();
		maxTaxon = BitSetUtils.max(allTaxa);
		children = new int[trees.size()][][];
		leafTaxon = new int[trees.size()][];
		for (var i = 0; i < trees.size(); i++) {
			var tree = trees.get(i);
			var index = new HashMap<Node, Integer>();
			var order = new ArrayList<Node>();
			tree.postorderTraversal(v -> {
				index.put(v, order.size());
				order.add(v);
			});
			children[i] = new int[order.size()][];
			leafTaxon[i] = new int[order.size()];
			for (var k = 0; k < order.size(); k++) {
				var v = order.get(k);
				var kids = new int[v.getOutDegree()];
				var c = 0;
				for (var w : v.children()) {
					kids[c++] = index.get(w);
				}
				children[i][k] = kids;
				leafTaxon[i][k] = v.isLeaf() ? tree.getTaxon(v) : 0;
			}
		}
	}

	/**
	 * the hybridization number that the ordering gives. Can be called from several threads.
	 *
	 * @param ordering the taxa in order (zero-based array of one-based taxa)
	 */
	public int score(int[] ordering) {
		var rank = PhyloFusionAlgorithm.ranking(ordering);
		// rows[t] holds, per tree, the sequence of taxon t; a HashMap, so that they are handed to the aligner in the
		// order in which PhyloFusionAlgorithm hands them over
		@SuppressWarnings("unchecked") HashMap<Integer, int[]>[] rows = new HashMap[maxTaxon + 1];
		var buffer = new int[maxTaxon + 1][];
		var length = new int[maxTaxon + 1];
		for (var i = 0; i < children.length; i++) {
			var kids = children[i];
			var taxon = leafTaxon[i];
			var minTaxon = new int[kids.length]; // the taxon of smallest rank below a node
			for (var v = 0; v < kids.length; v++) { // nodes are numbered in postorder
				if (kids[v].length == 0) {
					minTaxon[v] = taxon[v];
					length[taxon[v]] = 0;
				} else if (kids[v].length == 2) {
					var first = minTaxon[kids[v][0]];
					var second = minTaxon[kids[v][1]];
					var smaller = (rank[second] < rank[first] ? second : first);
					var other = (smaller == first ? second : first);
					minTaxon[v] = smaller;
					// the lineage of the other taxon ends here, and it is the next entry in the sequence of the smaller:
					finish(rows, buffer, length, other, i);
					var buf = buffer[smaller];
					if (buf == null)
						buf = buffer[smaller] = new int[8];
					else if (length[smaller] == buf.length)
						buf = buffer[smaller] = Arrays.copyOf(buf, 2 * buf.length);
					buf[length[smaller]++] = other;
				} else { // the root
					minTaxon[v] = minTaxon[kids[v][0]];
					finish(rows, buffer, length, minTaxon[v], i);
				}
			}
		}
		var total = 0;
		for (var t = 1; t <= maxTaxon; t++) {
			if (rows[t] != null)
				total += alignedLength(rows[t].values().toArray(new int[0][]));
		}
		return total - (nTaxa - 1);
	}

	private static void finish(HashMap<Integer, int[]>[] rows, int[][] buffer, int[] length, int t, int treeId) {
		var len = length[t];
		if (len > 0) {
			var sequence = new int[len];
			var buf = buffer[t];
			for (var k = 0; k < len; k++) {
				sequence[k] = buf[len - 1 - k]; // collected from the leaf up, wanted from the root down
			}
			if (rows[t] == null)
				rows[t] = new HashMap<>();
			rows[t].put(treeId, sequence);
		}
		length[t] = 0;
	}

	private int alignedLength(int[][] sequences) {
		if (sequences.length == 1)
			return sequences[0].length;
		var key = new Key(sequences);
		var value = cache.get(key);
		if (value == null) {
			value = progressive(sequences);
			var size = 0;
			for (var sequence : sequences) {
				size += sequence.length;
			}
			if (cachedTaxa.addAndGet(size) > MAX_CACHED_TAXA) { // start again rather than grow without bound
				cache.clear();
				cachedTaxa.set(size);
			}
			cache.put(key, value);
		}
		return value;
	}

	/**
	 * as HyperSequenceAligner.progressive, on sequences of single taxa: the two sequences with the most taxa in common
	 * are aligned and the result is put in their place, at the end
	 *
	 * @return the length of the aligned sequence
	 */
	private static int progressive(int[][] sequences) {
		var n = sequences.length;
		if (n == 2)
			return alignedLength(sequences[0], sequences[1]);
		var all = Arrays.copyOf(sequences, 2 * n - 1); // by id: the given ones, followed by the aligned ones as they are made
		var shared = new int[2 * n - 1][2 * n - 1]; // taxa written once for both, for a smaller and a larger id
		for (var p = 0; p < n; p++) {
			for (var q = p + 1; q < n; q++) {
				shared[p][q] = all[p].length + all[q].length - alignedLength(all[p], all[q]);
			}
		}
		var active = new int[n]; // ids of the sequences not yet aligned with another, increasing
		for (var id = 0; id < n; id++) {
			active[id] = id;
		}
		var count = n;
		var next = n;
		while (count > 2) {
			var bestP = 0;
			var bestQ = 1;
			for (var p = 0; p < count; p++) {
				for (var q = p + 1; q < count; q++) {
					if (shared[active[p]][active[q]] > shared[active[bestP]][active[bestQ]]) {
						bestP = p;
						bestQ = q;
					}
				}
			}
			var id = next++;
			all[id] = align(all[active[bestP]], all[active[bestQ]]);
			System.arraycopy(active, bestQ + 1, active, bestQ, count - bestQ - 1);
			System.arraycopy(active, bestP + 1, active, bestP, count - bestP - 2);
			count -= 2;
			if (count > 1) { // otherwise there is no choice left
				for (var k = 0; k < count; k++) {
					shared[active[k]][id] = all[active[k]].length + all[id].length - alignedLength(all[active[k]], all[id]);
				}
			}
			active[count++] = id;
		}
		return alignedLength(all[active[0]], all[active[1]]);
	}

	/**
	 * number of columns of an optimal alignment; two rows of the matrix suffice
	 */
	private static int alignedLength(int[] a, int[] b) {
		var prev = new int[b.length + 1];
		var row = new int[b.length + 1];
		for (var j = 1; j <= b.length; j++) {
			prev[j] = j;
		}
		for (var i = 1; i <= a.length; i++) {
			var ai = a[i - 1];
			row[0] = i;
			for (var j = 1; j <= b.length; j++) {
				var best = Math.min(prev[j], row[j - 1]) + 1;
				if (ai == b[j - 1] && prev[j - 1] + 1 < best)
					best = prev[j - 1] + 1;
				row[j] = best;
			}
			var tmp = prev;
			prev = row;
			row = tmp;
		}
		return prev[b.length];
	}

	/**
	 * an optimal alignment; among equally good steps: one for a alone, else one for b alone, else a match, walking
	 * from the end to the start, as HyperSequenceAligner does
	 */
	private static int[] align(int[] a, int[] b) {
		var matrix = new int[a.length + 1][b.length + 1]; // number of columns needed for the first i of a and j of b
		for (var i = 1; i <= a.length; i++) {
			matrix[i][0] = i;
		}
		for (var j = 1; j <= b.length; j++) {
			matrix[0][j] = j;
		}
		for (var i = 1; i <= a.length; i++) {
			var ai = a[i - 1];
			var row = matrix[i];
			var prev = matrix[i - 1];
			for (var j = 1; j <= b.length; j++) {
				var best = Math.min(prev[j], row[j - 1]) + 1;
				if (ai == b[j - 1] && prev[j - 1] + 1 < best)
					best = prev[j - 1] + 1;
				row[j] = best;
			}
		}
		var i = a.length;
		var j = b.length;
		var result = new int[matrix[i][j]];
		var k = result.length;
		while (i > 0 || j > 0) {
			var value = matrix[i][j];
			if (i > 0 && matrix[i - 1][j] + 1 == value)
				result[--k] = a[--i];
			else if (j > 0 && matrix[i][j - 1] + 1 == value)
				result[--k] = b[--j];
			else {
				result[--k] = a[--i];
				--j;
			}
		}
		return result;
	}
}
