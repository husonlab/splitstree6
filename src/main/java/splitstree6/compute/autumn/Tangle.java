/*
 *  Tangle.java Copyright (C) 2026 Daniel H. Huson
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

package splitstree6.compute.autumn;

import jloda.graph.Node;
import jloda.phylo.PhyloTree;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * the (h,k)-tangle of a set of rooted binary trees on three or four taxa:
 * h is the minimum hybridization number and k the number of tree-child networks with h reticulations
 * that display all the trees (Minghui Chen, bachelor thesis, Tübingen 2026).
 * The table am_lookup.tsv.gz was computed by Minghui Chen from L. Zhang's enumeration of all tree-child
 * networks on three and four leaves; it is loaded on first use.
 * Daniel Huson, 12.2026
 */
public record Tangle(int h, int k) {
	/**
	 * no tree-child network displays all the trees (on four leaves, h is capped at 3)
	 */
	public static final Tangle NO_NETWORK = new Tangle(-1, 0);

	public static final Tangle UNIQUE_TREE = new Tangle(0, 1);

	private static final String SEPARATOR = " || ";
	private static final String[] LABELS = {"a", "b", "c", "d"};

	private static Map<String, Tangle> table;

	/**
	 * the lookup table, loaded on first use
	 *
	 * @return canonical key to module
	 */
	public static synchronized Map<String, Tangle> getTable() {
		if (table == null) {
			var map = new HashMap<String, Tangle>(1 << 16);
			try (var ins = Tangle.class.getResourceAsStream("am_lookup.tsv.gz")) {
				if (ins == null)
					throw new IOException("Resource not found: am_lookup.tsv.gz");
				try (var reader = new BufferedReader(new InputStreamReader(new GZIPInputStream(ins), StandardCharsets.UTF_8))) {
					String line;
					while ((line = reader.readLine()) != null) {
						if (line.isBlank())
							continue;
						var t2 = line.lastIndexOf('\t');
						var t1 = line.lastIndexOf('\t', t2 - 1);
						map.put(line.substring(0, t1), new Tangle(Integer.parseInt(line.substring(t1 + 1, t2)), Integer.parseInt(line.substring(t2 + 1))));
					}
				}
			} catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
			table = map;
		}
		return table;
	}

	/**
	 * looks up the module for a set of trees given in canonical form on taxa a,b,c(,d)
	 *
	 * @param canonicalTrees canonical Newick strings, see canonical()
	 * @return the module, or null, if the set is not in the table (e.g. a tree is not binary)
	 */
	public static Tangle lookup(Collection<String> canonicalTrees) {
		var distinct = new TreeSet<>(canonicalTrees);
		if (distinct.size() == 1)
			return UNIQUE_TREE;
		return getTable().get(String.join(SEPARATOR, distinct));
	}

	/**
	 * labels the alive leaves of two Autumn trees on the same three or four alive taxa: the trees are restricted to
	 * the leaves that still carry taxa (Autumn keeps the leaves of removed taxa, with an empty taxon set), the
	 * alive leaves of the first tree are labeled a,b,c(,d) in order of their smallest taxon id and the leaves
	 * of the second tree are matched by taxon set
	 *
	 * @return taxon set to label, in label order, or null, if the trees are not on the same three or four alive leaves
	 */
	public static Map<BitSet, String> labelLeaves(Root root1, Root root2) {
		var leaves1 = root1.getAllLeaves().stream().filter(v -> v.getTaxa().cardinality() > 0).sorted(Comparator.comparingInt(v -> v.getTaxa().nextSetBit(0))).toList();
		var leaves2 = root2.getAllLeaves().stream().filter(v -> v.getTaxa().cardinality() > 0).toList();
		if (leaves1.size() < 3 || leaves1.size() > 4 || leaves2.size() != leaves1.size())
			return null;
		var leaf2label = new LinkedHashMap<BitSet, String>();
		for (var leaf : leaves1) {
			leaf2label.put(leaf.getTaxa(), LABELS[leaf2label.size()]);
		}
		for (var leaf : leaves2) {
			if (!leaf2label.containsKey(leaf.getTaxa()))
				return null;
		}
		return leaf2label;
	}

	/**
	 * the lookup key for two Autumn trees on the same three or four alive taxa, see labelLeaves()
	 *
	 * @return the key, or null, if the trees are not on the same three or four alive leaves
	 */
	public static String key(Root root1, Root root2) {
		var leaf2label = labelLeaves(root1, root2);
		if (leaf2label == null)
			return null;
		var trees = new TreeSet<String>();
		trees.add(canonical(root1, leaf2label));
		trees.add(canonical(root2, leaf2label));
		return String.join(SEPARATOR, trees);
	}

	/**
	 * the module for two Autumn trees on the same three or four leaves
	 *
	 * @return the module, or null, if not applicable or not in the table
	 */
	public static Tangle compute(Root root1, Root root2) {
		var key = key(root1, root2);
		if (key == null)
			return null;
		if (!key.contains(SEPARATOR))
			return UNIQUE_TREE;
		return getTable().get(key);
	}

	/**
	 * canonical Newick string of the tree induced on the labeled leaves: a leaf is its label, an internal node
	 * is the sorted list of its children; subtrees without labeled leaves are dropped and nodes with a single
	 * remaining child are suppressed
	 *
	 * @return the string, or null, if the subtree has no labeled leaf
	 */
	public static String canonical(Root root, Map<BitSet, String> leaf2label) {
		if (root.getOutDegree() == 0)
			return leaf2label.get(root.getTaxa());
		var parts = new ArrayList<String>();
		for (var e : root.outEdges()) {
			var part = canonical((Root) e.getTarget(), leaf2label);
			if (part != null)
				parts.add(part);
		}
		if (parts.isEmpty())
			return null;
		else if (parts.size() == 1)
			return parts.get(0);
		Collections.sort(parts);
		return "(" + String.join(",", parts) + ")";
	}

	/**
	 * does a canonical string (one tree or a key of several) contain a node with more than two children?
	 */
	public static boolean hasMultifurcation(String canonical) {
		var commas = new ArrayDeque<int[]>();
		for (var i = 0; i < canonical.length(); i++) {
			switch (canonical.charAt(i)) {
				case '(' -> commas.push(new int[1]);
				case ',' -> {
					if (!commas.isEmpty() && ++commas.peek()[0] >= 2)
						return true;
				}
				case ')' -> commas.pop();
			}
		}
		return false;
	}

	@Override
	public String toString() {
		if (h < 0)
			return "no tree-child network";
		else if (k == 1)
			return "Unique(h=" + h + ")";
		else
			return "AM(" + h + "|" + k + ")";
	}

	/**
	 * the label of a tangle node that stands for this module in a network: (h,k)-tangle
	 */
	public String tangleLabel() {
		return "(" + h + "," + k + ")" + TANGLE_SUFFIX;
	}

	public static final String TANGLE_SUFFIX = "-tangle";

	private static final Pattern TANGLE_LABEL = Pattern.compile("\\((\\d+),(\\d+)\\)" + TANGLE_SUFFIX);

	/**
	 * does this node carry a tangle label (h,k)-tangle, as placed by the Autumn algorithm with the collapse-tangles option?
	 */
	public static boolean isTangleNode(PhyloTree tree, Node v) {
		return tree.getNumberOfTaxa(v) == 0 && isTangleLabel(tree.getLabel(v));
	}

	/**
	 * is this a tangle label (h,k)-tangle? Such a label is never a taxon name
	 */
	public static boolean isTangleLabel(String label) {
		return label != null && TANGLE_LABEL.matcher(label).matches();
	}

	/**
	 * the hybridization number h carried by a tangle label (h,k)-tangle, or 0 if the label is not one
	 */
	public static int parseH(String label) {
		if (label == null)
			return 0;
		var matcher = TANGLE_LABEL.matcher(label);
		return (matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0);
	}

	/**
	 * the number of networks k carried by a tangle label (h,k)-tangle, or 0 if the label is not one
	 */
	public static int parseK(String label) {
		if (label == null)
			return 0;
		var matcher = TANGLE_LABEL.matcher(label);
		return (matcher.matches() ? Integer.parseInt(matcher.group(2)) : 0);
	}

	/**
	 * the text shown for a tangle label: (h,k), without the suffix
	 */
	public static String tangleDisplayText(String label) {
		return (label != null && label.endsWith(TANGLE_SUFFIX) ? label.substring(0, label.length() - TANGLE_SUFFIX.length()) : label);
	}

	/**
	 * the hybridization number of a network: the number of reticulate edges beyond the first at each node, plus the
	 * hybridization numbers of all tangle nodes
	 */
	public static int hybridizationNumber(PhyloTree tree) {
		return tree.nodeStream().mapToInt(v -> Math.max(0, v.getInDegree() - 1) + (isTangleNode(tree, v) ? parseH(tree.getLabel(v)) : 0)).sum();
	}

	/**
	 * does the network contain any tangle nodes?
	 */
	public static boolean hasTangleNodes(PhyloTree tree) {
		return tree.nodeStream().anyMatch(v -> isTangleNode(tree, v));
	}
}
