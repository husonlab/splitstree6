/*
 *  HyperSequenceAligner.java Copyright (C) 2026 Daniel H. Huson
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

import jloda.util.BitSetUtils;
import splitstree6.xtra.hyperstrings.HyperSequence;

import java.util.*;
import java.util.function.BinaryOperator;
import java.util.function.Function;

/**
 * computes a short common super-sequence of hyper-sequences, the per-taxon step of PhyloFusion
 * <p>
 * An element of a hyper-sequence is an unordered block of taxa (a multifurcation). Every input must be readable off
 * a common super-sequence: the taxa of each of its elements, in any order, after those of the element before. Entries
 * that an input does not use may lie in between, also between the taxa of one element: in the network, a tree passes
 * the nodes that it does not use, and its multifurcation is displayed resolved.
 * Two inputs are aligned exactly: the state is, for each input, how many elements remain and which taxa of the
 * current element are not yet written; either the taxa that both current elements have are written for both, or all
 * of one current element is written for that input alone. More than two inputs are aligned progressively, each time
 * the two that have the most taxa in common; that is a heuristic.
 * <p>
 * This replaces xtra.hyperstrings.ShortestCommonHyperSequence and ProgressiveSCS (and TracedSCS, the copy of them that
 * carried tree ids, removed 12.2026), which matched two elements whenever one contained the other, wrote their union,
 * and then removed from each element the taxa of the next. For elements of more than one taxon that produces a
 * sequence that some input does not embed into, so that the network did not display all trees. Do not reintroduce a
 * containment match.
 * <p>
 * Two sequences of single taxa are aligned as the replaced classes aligned them: same costs, same choice among
 * equally good alignments (written from the back: one for the first input alone, else one for the second, else a
 * match). The order of merging is another: the replaced classes took three inputs in the order given and four or more
 * up a UPGMA tree. So for three or more trees the networks are not those computed up to release 6.11.1, for binary
 * trees too; on random trees the present order gave slightly fewer reticulations, and writing alignments from the
 * start instead made no difference that could be measured (ai/lab/2026-12-16_phylofusion-review.md).
 * FastScore follows the same rules on sequences of single taxa; change both or neither.
 * Daniel Huson, 12.2026
 */
public class HyperSequenceAligner {
	/**
	 * one column of an alignment: the taxa written, and the position (zero-based) of the element of each input that
	 * they are taken from, or -1, if the column is not used by that input
	 */
	private record Column(BitSet taxa, int a, int b) {
	}

	/**
	 * compute a common super-sequence
	 *
	 * @return the super-sequence; the input itself, if there is only one; empty, if there is nothing to align
	 */
	public static HyperSequence apply(Collection<HyperSequence> hyperSequences) {
		var list = new ArrayList<HyperSequence>();
		for (var sequence : hyperSequences) {
			if (sequence.elements().stream().anyMatch(BitSet::isEmpty)) { // a node with one child gives an empty element
				sequence = new HyperSequence(new ArrayList<>(sequence.elements()));
				sequence.removeEmptyElements();
			}
			if (sequence.size() > 0)
				list.add(sequence);
		}
		if (list.isEmpty())
			return new HyperSequence();
		return progressive(list, HyperSequence::elements, (a, b) -> {
			var result = new HyperSequence();
			for (var column : new Alignment(a.elements(), b.elements()).columns()) {
				result.add(BitSetUtils.copy(column.taxa()));
			}
			return result;
		});
	}

	/**
	 * compute a common super-sequence, in which each taxon of each element carries the ids of the trees that use it
	 *
	 * @return the super-sequence; the input itself, if there is only one; empty, if there is nothing to align
	 */
	public static TracedHyperSequence applyTraced(Collection<TracedHyperSequence> hyperSequences) {
		var list = new ArrayList<TracedHyperSequence>();
		for (var sequence : hyperSequences) {
			if (sequence.elements().stream().anyMatch(TracedHyperSequence.Element::isEmpty)) {
				sequence = new TracedHyperSequence(new ArrayList<>(sequence.elements()));
				sequence.removeEmptyElements();
			}
			if (!sequence.isEmpty())
				list.add(sequence);
		}
		if (list.isEmpty())
			return new TracedHyperSequence();
		return progressive(list, HyperSequenceAligner::taxa, (a, b) -> {
			var result = new TracedHyperSequence();
			for (var column : new Alignment(taxa(a), taxa(b)).columns()) {
				var element = (column.a() >= 0 ? a.getElement(column.a()).inducedBy(column.taxa()) : null);
				if (column.b() >= 0) {
					var other = b.getElement(column.b()).inducedBy(column.taxa());
					if (element == null)
						element = other;
					else
						element.mergeMetadata(other);
				}
				result.add(element);
			}
			return result;
		});
	}

	private static List<BitSet> taxa(TracedHyperSequence sequence) {
		var list = new ArrayList<BitSet>(sequence.size());
		for (var element : sequence.elements()) {
			list.add(element.taxa());
		}
		return list;
	}

	/**
	 * align the two sequences that have the most taxa in common, put the result in their place, at the end, and repeat.
	 * Of several such pairs, the first is taken, in the order of the sequences
	 */
	private static <S> S progressive(List<S> sequences, Function<S, List<BitSet>> taxa, BinaryOperator<S> align) {
		var n = sequences.size();
		if (n == 1)
			return sequences.get(0);
		// sequences and their properties, by id: the given ones, followed by the aligned ones as they are made
		var all = new ArrayList<>(sequences);
		var elements = new ArrayList<List<BitSet>>();
		var size = new int[2 * n - 1];
		for (var id = 0; id < n; id++) {
			elements.add(taxa.apply(sequences.get(id)));
			size[id] = size(elements.get(id));
		}
		var shared = new int[2 * n - 1][2 * n - 1]; // taxa written once for both, for a smaller and a larger id
		if (n > 2) {
			for (var p = 0; p < n; p++) {
				for (var q = p + 1; q < n; q++) {
					shared[p][q] = size[p] + size[q] - new Alignment(elements.get(p), elements.get(q)).cost();
				}
			}
		}
		var active = new ArrayList<Integer>(); // ids of the sequences not yet aligned with another, increasing
		for (var id = 0; id < n; id++) {
			active.add(id);
		}
		while (active.size() > 2) {
			var bestP = 0;
			var bestQ = 1;
			for (var p = 0; p < active.size(); p++) {
				for (var q = p + 1; q < active.size(); q++) {
					if (shared[active.get(p)][active.get(q)] > shared[active.get(bestP)][active.get(bestQ)]) {
						bestP = p;
						bestQ = q;
					}
				}
			}
			var id = all.size();
			all.add(align.apply(all.get(active.get(bestP)), all.get(active.get(bestQ))));
			elements.add(taxa.apply(all.get(id)));
			size[id] = size(elements.get(id));
			active.remove(bestQ);
			active.remove(bestP);
			if (active.size() > 1) { // otherwise there is no choice left
				for (var other : active) {
					shared[other][id] = size[other] + size[id] - new Alignment(elements.get(other), elements.get(id)).cost();
				}
			}
			active.add(id);
		}
		return align.apply(all.get(active.get(0)), all.get(active.get(1)));
	}

	private static int size(List<BitSet> elements) {
		var size = 0;
		for (var element : elements) {
			size += element.cardinality();
		}
		return size;
	}

	/**
	 * the exact alignment of two sequences of non-empty blocks.
	 * <p>
	 * A state is (i, x, j, y): the first i elements of a remain and x is the unwritten part of the last of them, and
	 * the same for b. The cost of a state is the least number of taxa that must still be written. Three steps lead out
	 * of a state: write all of x for a alone, write all of y for b alone, or write the taxa in both x and y for both.
	 * Any taxon in both x and y can be written for both first without loss (move it to the front of both blocks), and
	 * if there is none, the first block to be completed can be written in one piece, so these steps suffice.
	 */
	private static final class Alignment {
		private final BitSet[] a;
		private final BitSet[] b;
		private final int[] taxonA; // the taxon of an element that has only one, else 0
		private final int[] taxonB;
		private final int[][] full; // cost of the states in which x and y are complete elements
		private HashMap<State, Integer> partial; // cost of all other states; not needed for sequences of single taxa

		private record State(int i, BitSet x, int j, BitSet y) {
		}

		Alignment(List<BitSet> first, List<BitSet> second) {
			a = first.toArray(new BitSet[0]);
			b = second.toArray(new BitSet[0]);
			taxonA = singleTaxa(a);
			taxonB = singleTaxa(b);
			full = new int[a.length + 1][b.length + 1];
			// row by row, so that all complete states that a state can lead to are known:
			for (var i = 0; i <= a.length; i++) {
				for (var j = (i == 0 ? 1 : 0); j <= b.length; j++) {
					var best = Integer.MAX_VALUE;
					if (i > 0)
						best = full[i - 1][j] + a[i - 1].cardinality();
					if (j > 0)
						best = Math.min(best, full[i][j - 1] + b[j - 1].cardinality());
					if (i > 0 && j > 0) {
						if (taxonA[i - 1] != 0 && taxonB[j - 1] != 0) {
							if (taxonA[i - 1] == taxonB[j - 1])
								best = Math.min(best, full[i - 1][j - 1] + 1);
						} else if (a[i - 1].intersects(b[j - 1]))
							best = Math.min(best, costOfMatch(i, a[i - 1], j, b[j - 1]));
					}
					full[i][j] = best;
				}
			}
		}

		private static int[] singleTaxa(BitSet[] elements) {
			var result = new int[elements.length];
			for (var i = 0; i < elements.length; i++) {
				if (elements[i].cardinality() == 1)
					result[i] = elements[i].nextSetBit(0);
			}
			return result;
		}

		/**
		 * the number of taxa in the aligned sequence
		 */
		int cost() {
			return full[a.length][b.length];
		}

		/**
		 * the last of the first i elements, or null
		 */
		private static BitSet last(BitSet[] elements, int i) {
			return i > 0 ? elements[i - 1] : null;
		}

		private int cost(int i, BitSet x, int j, BitSet y) {
			if (x == last(a, i) && y == last(b, j)) // a complete element is passed as the object in the array
				return full[i][j];
			if (partial == null)
				partial = new HashMap<>();
			var state = new State(i, x, j, y);
			var value = partial.get(state);
			if (value == null) {
				var best = Integer.MAX_VALUE;
				if (i > 0)
					best = x.cardinality() + cost(i - 1, last(a, i - 1), j, y);
				if (j > 0)
					best = Math.min(best, y.cardinality() + cost(i, x, j - 1, last(b, j - 1)));
				if (i > 0 && j > 0 && x.intersects(y))
					best = Math.min(best, costOfMatch(i, x, j, y));
				value = best;
				partial.put(state, value);
			}
			return value;
		}

		private int costOfMatch(int i, BitSet x, int j, BitSet y) {
			var both = BitSetUtils.intersection(x, y);
			var restX = BitSetUtils.minus(x, both);
			var restY = BitSetUtils.minus(y, both);
			return both.cardinality() + (restX.isEmpty() ? (restY.isEmpty() ? cost(i - 1, last(a, i - 1), j - 1, last(b, j - 1)) : cost(i - 1, last(a, i - 1), j, restY))
					: (restY.isEmpty() ? cost(i, restX, j - 1, last(b, j - 1)) : cost(i, restX, j, restY)));
		}

		/**
		 * the columns of an optimal alignment. Among equally good steps: for a alone, else for b alone, else for both,
		 * walking from the end of the sequences to the start, which is the first alignment that the trace back of
		 * ShortestCommonHyperSequence reported
		 */
		ArrayList<Column> columns() {
			var columns = new ArrayList<Column>();
			var i = a.length;
			var j = b.length;
			var x = last(a, i);
			var y = last(b, j);
			while (i > 0 || j > 0) {
				var value = cost(i, x, j, y);
				if (i > 0 && x.cardinality() + cost(i - 1, last(a, i - 1), j, y) == value) {
					columns.add(new Column(x, i - 1, -1));
					x = last(a, --i);
				} else if (j > 0 && y.cardinality() + cost(i, x, j - 1, last(b, j - 1)) == value) {
					columns.add(new Column(y, -1, j - 1));
					y = last(b, --j);
				} else {
					var both = BitSetUtils.intersection(x, y);
					columns.add(new Column(both, i - 1, j - 1));
					var restX = BitSetUtils.minus(x, both);
					var restY = BitSetUtils.minus(y, both);
					x = (restX.isEmpty() ? last(a, --i) : restX);
					y = (restY.isEmpty() ? last(b, --j) : restY);
				}
			}
			Collections.reverse(columns);
			return columns;
		}
	}
}
