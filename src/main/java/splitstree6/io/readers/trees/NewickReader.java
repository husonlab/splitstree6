/*
 *  NewickReader.java Copyright (C) 2024 Daniel H. Huson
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

package splitstree6.io.readers.trees;

import splitstree6.compute.autumn.Tangle;
import splitstree6.utils.Warnings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import jloda.graph.DAGTraversals;
import jloda.phylo.CommentData;
import jloda.phylo.NewickIO;
import jloda.phylo.PhyloTree;
import jloda.util.*;
import jloda.util.progress.ProgressListener;
import splitstree6.data.TaxaBlock;
import splitstree6.data.TreesBlock;
import splitstree6.utils.TreesUtils;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

/**
 * reads trees in Newick format,
 * Daniel Huson, Daria Evseeva, 2017
 */
public class NewickReader extends TreesReader {
	public static final String[] extensions = {"tree", "tre", "trees", "new", "newick", "nwk", "treefile"};
	private final BooleanProperty optionConvertMultiLabeledTree = new SimpleBooleanProperty(false);

	public NewickReader() {
		setFileExtensions(extensions);
	}

	@Override
	public void read(ProgressListener progress, String inputFile, TaxaBlock taxa, TreesBlock treesBlock) throws IOException {
		try (var it = new FileLineIterator(inputFile)) {
			read(progress, it, taxa, treesBlock);
		}
		// Name trees after the source file, so that e.g. opening "input.tre" yields input-1, input-2, ... rather than
		// the generic tree-1, tree-2. Only auto-numbered trees (name null/blank or "tree-...") are renamed; trees that
		// carried an explicit name in the file (e.g. via an [&&NHX:GN=...] comment) are left untouched. Trees read from
		// a non-file source (pasted text, the input editor) go through the other read() overload and keep tree-N.
		var base = FileUtils.getFileNameWithoutPathOrSuffix(inputFile);
		if (base != null && !base.isBlank() && !base.equals("tree")) {
			var i = 0;
			for (var tree : treesBlock.getTrees()) {
				i++;
				var name = tree.getName();
				if (name == null || name.isBlank() || name.startsWith("tree-"))
					tree.setName(base + "-" + i);
			}
		}
	}

	public void read(ProgressListener progress, ICloseableIterator<String> it, TaxaBlock taxa, TreesBlock treesBlock) throws IOException {
		var lineno = 0;
		progress.setMaximum(it.getMaximumProgress());
		progress.setProgress(0);

		final var taxName2Id = new HashMap<String, Integer>(); // starts at 1
		final var taxonNamesFound = new HashSet<String>();
		final var orderedTaxonNames = new ArrayList<String>();

		final var parts = new ArrayList<String>();

		treesBlock.clear();
		treesBlock.setReticulated(false);
		treesBlock.setPartial(false);
		treesBlock.setRooted(true);

		// read in the trees
		var newickIO = new NewickIO();
		newickIO.allowMultiLabeledNodes = false;
		newickIO.setNewickNodeCommentConsumer(CommentData.createDataNodeConsumer());
		newickIO.setNewickEdgeCommentConsumer(CommentData.createDataEdgeConsumer());

		while (it.hasNext()) {
			lineno++;
			// var line = StringUtils.removeComments(it.next(), '[', ']');
			var line = it.next().trim();
			if (line.endsWith(";")) {
				final String treeLine;
				if (!parts.isEmpty()) {
					parts.add(line);
					treeLine = StringUtils.toString(parts, "");
					parts.clear();
				} else
					treeLine = line;
				final var tree = new PhyloTree();
				try {
						newickIO.parseBracketNotation(tree, treeLine, true);
						if (newickIO.isInputHasMultiLabels())
							throw new IOException("Tree contains multiple copies of the same label");
					//System.err.println(tree.toBracketString(false));
				} catch (Exception ex) {
					throw new IOExceptionWithLineNumber(lineno, new IOException(ex));
				}

				if (TreesUtils.hasNumbersOnLeafNodes(tree)) {
					Warnings.show("Leaf nodes have integer labels 'i', converting to t'i'");
					for (var v : tree.leaves()) {
						if (NumberUtils.isInteger(tree.getLabel(v))) {
							tree.setLabel(v, "t" + tree.getLabel(v));
						}
					}
				}

				final var labelList = getNodeLabels(tree, true);
				final var labelSet = new HashSet<>(labelList);
				final var multiLabeled = (labelSet.size() < labelList.size());

				if (multiLabeled) {
					if (isOptionConvertMultiLabeledTree()) {
						final var seen = new HashSet<String>();
						for (var v : tree.nodes()) {
							var label = tree.getLabel(v);
							if (label != null) {
								var count = 1;
								while (seen.contains(label)) {
									label = tree.getLabel(v) + "-" + (++count);
								}
								if (count > 1)
									tree.setLabel(v, label);
								seen.add(label);
							}
						}
					} else {
						for (var z : labelSet) {
							labelList.remove(z);
						}
						throw new IOExceptionWithLineNumber(lineno, "Name appears multiple times in tree: " + labelList.get(0));
					}
				}

				if (taxonNamesFound.isEmpty()) {
					for (var name : labelList) {
						taxonNamesFound.add(name);
						orderedTaxonNames.add(name);
						taxName2Id.put(name, orderedTaxonNames.size());
					}
				} else {
					if (!taxonNamesFound.equals(IteratorUtils.asSet(labelList))) {
						treesBlock.setPartial(true);
						for (var name : labelList) {
							if (!taxonNamesFound.contains(name)) {
								if (false)
									System.err.println("Additional taxon name: " + name);
								taxonNamesFound.add(name);
								orderedTaxonNames.add(name);
								taxName2Id.put(name, orderedTaxonNames.size());
							}
						}
					}
				}
				for (var v : tree.nodes()) {
					final var label = tree.getLabel(v);
					if (label != null && !label.isEmpty()) {
						if (taxonNamesFound.contains(label)) { // need to check that this is a taxon name, could also be a number placed on the root...
							tree.addTaxon(v, taxName2Id.get(label));
						}
					}
				}

				if (!treesBlock.isReticulated() && tree.hasReticulateEdges()) {
					treesBlock.setReticulated(true);
				}

				treesBlock.getTrees().add(tree);
				if (tree.getName() == null || tree.getName().isBlank())
					tree.setName("tree-" + treesBlock.size());

				progress.setProgress(it.getProgress());
			} else
				parts.add(line);
		}
		if (!parts.isEmpty())
			System.err.println("Ignoring trailing lines at end of file:\n" + StringUtils.abbreviateDotDotDot(StringUtils.toString(parts, "\n"), 400));
		taxa.addTaxaByNames(orderedTaxonNames);
	}

	public boolean isOptionConvertMultiLabeledTree() {
		return optionConvertMultiLabeledTree.get();
	}

	public BooleanProperty optionConvertMultiLabeledTreeProperty() {
		return optionConvertMultiLabeledTree;
	}

	public void setOptionConvertMultiLabeledTree(boolean optionConvertMultiLabeledTree) {
		this.optionConvertMultiLabeledTree.set(optionConvertMultiLabeledTree);
	}

	/**
	 * list node labels in pre-order
	 *
	 * @param ignoreInternalNumericalLabels if set, will ignore number labels on internal nodes
	 * @return list
	 */
	public static List<String> getNodeLabels(PhyloTree tree, boolean ignoreInternalNumericalLabels) {
		final var list = new ArrayList<String>();
		DAGTraversals.preOrderTraversal(tree.getRoot(), v -> {
			var label = tree.getLabel(v);
			if (label != null && (v.isLeaf() || !(ignoreInternalNumericalLabels && NumberUtils.isDouble(label))) && !Tangle.isTangleLabel(label))
				list.add(label);
		}, true);
		return list;
	}

	@Override
	public boolean accepts(String file) {
		if (!super.accepts(file))
			return false;
		else {
			String line = FileUtils.getFirstLineFromFileIgnoreEmptyLines(new File(file), "#", 20);
			return acceptsFirstLine(line);
		}
	}

	private static final Pattern splitNewickPattern = Pattern.compile(".*<\\s*\\d+\\s*\\|.*");

	public boolean acceptsFirstLine(String text) {
		var line = StringUtils.getFirstLine(text);
		return line.startsWith("(") && !splitNewickPattern.matcher(line).matches();
	}
}
