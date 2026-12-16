/*
 *  PhyloFusionAlgorithmTest.java Copyright (C) 2026 Daniel H. Huson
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

import jloda.phylo.PhyloTree;
import jloda.util.progress.ProgressSilent;
import org.junit.jupiter.api.Test;
import splitstree6.xtra.hyperstrings.HyperSequence;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static splitstree6.testing.TestUtils.*;

/**
 * the parts of the PhyloFusion algorithm: the alignment of hyper-sequences, the fast scoring of orderings and the
 * taxa that no sequence mentions
 */
public class PhyloFusionAlgorithmTest {
	private static int numberOfTaxa(HyperSequence sequence) {
		return sequence.elements().stream().mapToInt(BitSet::cardinality).sum();
	}

	/**
	 * can the input be read off the result: the taxa of each element at positions after those of the element before
	 * and before those of the next. Taking each taxon at its first possible position leaves most room for the rest.
	 */
	private static boolean embeds(HyperSequence input, HyperSequence result) {
		var position = 0;
		for (var element : input.elements()) {
			var remaining = (BitSet) element.clone();
			while (!remaining.isEmpty()) {
				if (position == result.size()) return false;
				remaining.andNot(result.get(position++));
			}
		}
		return true;
	}

	private static List<int[]> linearizations(HyperSequence sequence) {
		var result = new ArrayList<int[]>();
		result.add(new int[0]);
		for (var element : sequence.elements()) {
			var orders = new ArrayList<int[]>();
			permute(element.stream().toArray(), 0, orders);
			var extended = new ArrayList<int[]>();
			for (var prefix : result) {
				for (var order : orders) {
					var joined = Arrays.copyOf(prefix, prefix.length + order.length);
					System.arraycopy(order, 0, joined, prefix.length, order.length);
					extended.add(joined);
				}
			}
			result = extended;
		}
		return result;
	}

	private static void permute(int[] values, int k, List<int[]> result) {
		if (k == values.length) result.add(values.clone());
		for (var i = k; i < values.length; i++) {
			swap(values, k, i);
			permute(values, k + 1, result);
			swap(values, k, i);
		}
	}

	private static void swap(int[] values, int i, int j) {
		var tmp = values[i];
		values[i] = values[j];
		values[j] = tmp;
	}

	/**
	 * length of the shortest common super-sequence of two sequences of single taxa: the two lengths less the longest
	 * common subsequence
	 */
	private static int shortestCommonSuperSequence(int[] a, int[] b) {
		var lcs = new int[a.length + 1][b.length + 1];
		for (var i = 1; i <= a.length; i++)
			for (var j = 1; j <= b.length; j++)
				lcs[i][j] = (a[i - 1] == b[j - 1] ? lcs[i - 1][j - 1] + 1 : Math.max(lcs[i - 1][j], lcs[i][j - 1]));
		return a.length + b.length - lcs[a.length][b.length];
	}

	/**
	 * a random sequence of blocks, in which no taxon occurs twice
	 */
	private static HyperSequence randomSequence(int ntax, int maxElements, int maxBlock, Random random) {
		var taxa = new ArrayList<Integer>();
		for (var t = 1; t <= ntax; t++) taxa.add(t);
		Collections.shuffle(taxa, random);
		var sequence = new HyperSequence();
		var elements = 1 + random.nextInt(maxElements);
		var next = 0;
		for (var e = 0; e < elements && next < ntax; e++) {
			var element = new BitSet();
			for (var size = 1 + random.nextInt(maxBlock); size > 0 && next < ntax; size--) element.set(taxa.get(next++));
			sequence.add(element);
		}
		return sequence;
	}

	@Test
	void alignsSequencesOfSingleTaxa() {
		assertEquals(HyperSequence.parse("1 : 2 : 3"), HyperSequenceAligner.apply(List.of(HyperSequence.parse("1 : 2 : 3"))));
		// 1 must come before 2 and 3, and 4 after them, so there is only one sequence of four taxa
		assertEquals(HyperSequence.parse("1 : 2 : 3 : 4"), HyperSequenceAligner.apply(List.of(HyperSequence.parse("1 : 2 : 3"), HyperSequence.parse("2 : 3 : 4"))));
		// nothing in common
		assertEquals(5, numberOfTaxa(HyperSequenceAligner.apply(List.of(HyperSequence.parse("1 : 2"), HyperSequence.parse("3 : 4 : 5")))));
		assertEquals(0, HyperSequenceAligner.apply(new ArrayList<>()).size());
	}

	@Test
	void alignsSequencesOfBlocks() {
		// a multifurcation that both have is kept in one piece
		assertEquals(HyperSequence.parse("1 2 3 : 4"), HyperSequenceAligner.apply(List.of(HyperSequence.parse("1 2 3 : 4"), HyperSequence.parse("1 2 3 : 4"))));

		// the block 1 2 can be read as 2 then 1, so three taxa suffice
		var a = HyperSequence.parse("1 2 : 3");
		var b = HyperSequence.parse("2 : 1 : 3");
		assertEquals(HyperSequence.parse("2 : 1 : 3"), HyperSequenceAligner.apply(List.of(a, b)));

		// the taxa of a block need not be next to each other: 3 may lie between 1 and 2, because a tree that does not use
		// the entry for 3 just passes it, and its multifurcation is then displayed resolved
		assertEquals(HyperSequence.parse("1 : 3 : 2"), HyperSequenceAligner.apply(List.of(HyperSequence.parse("1 2"), HyperSequence.parse("1 : 3 : 2"))));

		// 3 comes after the block in one sequence and before it in the other, so either 3 or the block is needed twice
		a = HyperSequence.parse("1 2 : 3");
		b = HyperSequence.parse("3 : 1 2");
		assertEquals(HyperSequence.parse("3 : 1 2 : 3"), HyperSequenceAligner.apply(List.of(a, b)));

		// an element without taxa, as a node with one child gives, is ignored
		var withEmpty = HyperSequence.parse("1 : 2");
		withEmpty.elements().add(1, new BitSet());
		assertEquals(HyperSequence.parse("1 : 2 : 3"), HyperSequenceAligner.apply(List.of(withEmpty, HyperSequence.parse("2 : 3"))));
	}

	@Test
	void theTwoSequencesWithTheMostTaxaInCommonAreAlignedFirst() {
		// There are four taxa, so no result has fewer than four, and 1 : 2 : 3 : 4 is the only sequence of four that all
		// three can be read off. The first and the third have two taxa in common, more than any other pair, and give
		// 1 : 2 : 3, to which the second adds 4. Taken in the order given, the first two, which have nothing in common,
		// would be written one after the other, and whichever comes first, the third does not fit into four taxa.
		var sequences = List.of(HyperSequence.parse("1 : 2"), HyperSequence.parse("3 : 4"), HyperSequence.parse("1 : 2 : 3"));
		assertEquals(HyperSequence.parse("1 : 2 : 3 : 4"), HyperSequenceAligner.apply(sequences));

		// the same with a fourth sequence, which has three taxa in common with what the first and third give
		sequences = List.of(HyperSequence.parse("1 : 2"), HyperSequence.parse("3 : 4"), HyperSequence.parse("1 : 2 : 3"), HyperSequence.parse("2 : 3 : 4"));
		assertEquals(HyperSequence.parse("1 : 2 : 3 : 4"), HyperSequenceAligner.apply(sequences));
	}

	@Test
	void twoSequencesOfBlocksAreAlignedOptimally() {
		// the least number of taxa is the shortest common super-sequence over all ways of ordering the blocks
		var random = new Random(96);
		for (var r = 0; r < 300; r++) {
			var a = randomSequence(6, 3, 3, random);
			var b = randomSequence(6, 3, 3, random);
			var best = Integer.MAX_VALUE;
			for (var x : linearizations(a))
				for (var y : linearizations(b))
					best = Math.min(best, shortestCommonSuperSequence(x, y));
			var result = HyperSequenceAligner.apply(List.of(a, b));
			assertEquals(best, numberOfTaxa(result), a + " and " + b + " gave " + result);
			assertTrue(embeds(a, result) && embeds(b, result), a + " and " + b + " gave " + result);
		}
	}

	@Test
	void everySequenceCanBeReadOffTheResult() {
		var random = new Random(97);
		for (var r = 0; r < 200; r++) {
			var sequences = new ArrayList<HyperSequence>();
			for (var k = 2 + random.nextInt(7); k > 0; k--) sequences.add(randomSequence(9, 6, 3, random));
			var result = HyperSequenceAligner.apply(sequences);
			var most = 0;
			var sum = 0;
			for (var sequence : sequences) {
				assertTrue(embeds(sequence, result), sequence + " not in " + result);
				most = Math.max(most, numberOfTaxa(sequence));
				sum += numberOfTaxa(sequence);
			}
			assertTrue(numberOfTaxa(result) >= most && numberOfTaxa(result) <= sum, "run " + r);
			for (var i = 0; i + 1 < result.size(); i++)
				assertFalse(result.get(i).intersects(result.get(i + 1)), "consecutive elements share a taxon: " + result);

			// the traced variant gives the same sequence, and says for each taxon which inputs use it
			var traced = new ArrayList<TracedHyperSequence>();
			for (var id = 0; id < sequences.size(); id++) {
				var sequence = new TracedHyperSequence();
				for (var element : sequences.get(id).elements()) sequence.add(TracedHyperSequence.Element.fromTaxaAndTree(element, id));
				traced.add(sequence);
			}
			var tracedResult = HyperSequenceAligner.applyTraced(traced);
			assertEquals(result.elements(), tracedResult.elements().stream().map(TracedHyperSequence.Element::taxa).toList(), "run " + r);
			for (var id = 0; id < sequences.size(); id++) {
				var used = new HyperSequence();
				for (var element : tracedResult.elements()) {
					var mine = new BitSet();
					for (var t = element.taxa().nextSetBit(0); t >= 0; t = element.taxa().nextSetBit(t + 1))
						if (element.getTreeIds(t).get(id)) mine.set(t);
					if (!mine.isEmpty()) used.add(mine);
				}
				// what is marked for an input is that input, with some blocks cut into pieces
				assertEquals(numberOfTaxa(sequences.get(id)), numberOfTaxa(used), "run " + r + " input " + id);
				assertTrue(embeds(sequences.get(id), used), sequences.get(id) + " not marked in " + tracedResult);
			}
		}
	}

	/**
	 * the tree with a root of out-degree one on top, as PhyloFusionAlgorithm.apply sets it up
	 */
	private static PhyloTree rooted(String newick) {
		var tree = tree(newick);
		var root = tree.newNode();
		tree.newEdge(root, tree.getRoot());
		tree.setRoot(root);
		return tree;
	}

	/**
	 * the search starts with the taxa that more of the trees have, and otherwise in the order of their numbers
	 */
	@Test
	void theSearchStartsWithTheTaxaThatMoreTreesHave() {
		var all = set(1, 2, 3, 4, 5, 6);
		// t2 and t5 are in three trees, t1, t4 and t6 in two, t3 in one
		assertArrayEquals(new int[]{2, 5, 1, 4, 6, 3}, PhyloFusionAlgorithm.seedOrdering(all, List.of(set(1, 2, 4, 5), set(2, 3, 5, 6), set(1, 2, 4, 5, 6))));
		// trees on the same taxa: the order of the numbers
		assertArrayEquals(new int[]{1, 2, 3, 4, 5, 6}, PhyloFusionAlgorithm.seedOrdering(all, List.of(all, all)));
	}

	@Test
	void fastScoreAgrees() throws Exception {
		var random = new Random(98);
		for (var r = 0; r < 40; r++) {
			var n = 5 + random.nextInt(20);
			var allTaxa = new BitSet();
			allTaxa.set(1, n + 1);
			var trees = new ArrayList<PhyloTree>();
			var treeTaxa = new ArrayList<BitSet>();
			for (var k = 2 + random.nextInt(7); k > 0; k--) { // from three trees on, the order of merging matters
				trees.add(rooted(randomNewick(n, random, false)));
				treeTaxa.add(allTaxa);
			}
			var fastScore = FastScore.create(trees, allTaxa);
			assertNotNull(fastScore);
			for (var o = 0; o < 10; o++) {
				var list = new ArrayList<Integer>();
				for (var t = 1; t <= n; t++) list.add(t);
				Collections.shuffle(list, random);
				var ordering = list.stream().mapToInt(t -> t).toArray();
				assertEquals(PhyloFusionAlgorithm.evaluate(new ProgressSilent(), false, false, allTaxa, treeTaxa, trees, ordering, 0), fastScore.score(ordering), "data set " + r);
				assertEquals(fastScore.score(ordering), fastScore.score(ordering)); // the second answer is from the cache
			}
		}
	}

	@Test
	void fastScoreOnlyForBinaryTreesOnTheSameTaxa() {
		var allTaxa = new BitSet();
		allTaxa.set(1, 5);
		var binary = rooted("((t1,t2),(t3,t4));");
		assertNotNull(FastScore.create(List.of(binary), allTaxa));
		assertNull(FastScore.create(List.of(binary, rooted("((t1,t2,t3),t4);")), allTaxa));
		assertNull(FastScore.create(List.of(tree("((t1,t2),(t3,t4));")), allTaxa)); // no root of out-degree one
		allTaxa.set(5);
		assertNull(FastScore.create(List.of(binary), allTaxa)); // t5 is missing
	}

	@Test
	void taxaThatNoSequenceMentionsAreAttachedToTheFirst() {
		// taxa 1 to 5 in this order; 3 and 5 occur in no element, 2 and 4 do
		var taxonRank = new int[]{0, 1, 2, 3, 4, 5};
		var allTaxa = new BitSet();
		allTaxa.set(1, 6);
		var map = new HashMap<Integer, HyperSequence>();
		map.put(1, HyperSequence.parse("2"));
		map.put(3, HyperSequence.parse("4"));
		assertEquals(2 - 4, PhyloFusionAlgorithm.computeHybridizationNumber(5, map)); // two roots too many
		PhyloFusionAlgorithm.attachOrphans(allTaxa, taxonRank, map);
		assertEquals(HyperSequence.parse("3 : 5 : 2"), map.get(1));
		assertEquals(HyperSequence.parse("4"), map.get(3));
		assertEquals(0, PhyloFusionAlgorithm.computeHybridizationNumber(5, map));
		var network = PhyloFusionAlgorithm.computeNetwork(taxonRank, map);
		assertEquals(1, network.nodeStream().filter(v -> v.getInDegree() == 0).count());
		assertEquals(5, network.nodeStream().filter(v -> v.isLeaf()).count());
		assertEquals(0, network.nodeStream().filter(v -> v.getInDegree() > 1).count());
	}
}
