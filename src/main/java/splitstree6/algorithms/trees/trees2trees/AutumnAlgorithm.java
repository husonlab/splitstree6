/*
 *  AutumnAlgorithm.java Copyright (C) 2024 Daniel H. Huson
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

package splitstree6.algorithms.trees.trees2trees;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import jloda.phylo.PhyloTree;
import jloda.util.BitSetUtils;
import jloda.util.CollectionUtils;
import jloda.util.Single;
import jloda.util.progress.ProgressListener;
import splitstree6.compute.autumn.hybridnetwork.ComputeHybridizationNetwork;
import splitstree6.compute.autumn.hybridnumber.RerootByHybridNumber;
import splitstree6.compute.phylofusion.NetworkUtils;
import splitstree6.data.TaxaBlock;
import splitstree6.data.TreesBlock;
import splitstree6.main.SplitsTree6;
import splitstree6.utils.TreesUtils;
import splitstree6.utils.Warnings;

import java.io.IOException;
import java.util.List;

/**
 * the autumn algorithm for computing hybridization networks
 */
public class AutumnAlgorithm extends Trees2Trees {

	private final IntegerProperty optionFirstTree = new SimpleIntegerProperty(this, "optionFirstTree", 1);
	private final IntegerProperty optionSecondTree = new SimpleIntegerProperty(this, "optionSecondTree", 2);

	private final BooleanProperty optionOnlyOneNetwork = new SimpleBooleanProperty(this, "optionOnlyOneNetwork", true);
	private final BooleanProperty optionRerootToMinimize = new SimpleBooleanProperty(this, "optionRerootToMinimize", false);
	private final BooleanProperty optionTreeChildOnly = new SimpleBooleanProperty(this, "optionTreeChildOnly", false);
	private final BooleanProperty optionCollapseTangles = new SimpleBooleanProperty(this, "optionCollapseTangles", false);

	@Override
	public List<String> listOptions() {
		var list = List.of(optionFirstTree.getName(), optionSecondTree.getName(), optionOnlyOneNetwork.getName(),
				optionRerootToMinimize.getName(), optionTreeChildOnly.getName());
		if (SplitsTree6.isAllowExperimental()) {
			list = CollectionUtils.concatenate(list, List.of(optionCollapseTangles.getName()));
		}
		return list;
	}

	@Override
	public String getToolTip(String optionName) {
		if (!optionName.startsWith("option")) {
			optionName = "option" + optionName;
		}
		return switch (optionName) {
			case "optionOnlyOneNetwork" -> "Report only one network";
			case "optionFirstTree" -> "index of the first tree";
			case "optionSecondTree" -> "index of the second tree";
			case "optionRerootToMinimize" -> "reroot input trees to minimize hybridization number";
			case "optionTreeChildOnly" ->
					"report only tree-child networks (every internal node has a child that is a tree node)";
			case "optionCollapseTangles" ->
					"experimental: collapse a subproblem on three or four taxa whose tangle is known from the lookup table into one node labeled (h,k)-tangle, h = hybridization number, k = number of networks";
			default -> super.getToolTip(optionName);
		};
	}

	@Override
	public String getCitation() {
		return "Huson & Linz 2018; DH Huson and S. Linz. Autumn Algorithm—Computation of Hybridization Networks for Realistic Phylogenetic Trees. "
			   + "IEEE/ACM TCBB: 15:398-420, 2018.";
	}

	@Override
	public String getShortDescription() {
		return "Computes all minimum hybridization networks using the Autumn algorithm";
	}

	@Override
	public boolean isApplicable(TaxaBlock taxa, TreesBlock datablock) {
		return datablock.getNTrees() >= 2 && !datablock.isReticulated();
	}

	@Override
	public void compute(ProgressListener progress, TaxaBlock taxaBlock, TreesBlock treesBlock, TreesBlock outputData) throws IOException {
		TreesUtils.checkTaxonIntersection(treesBlock.getTrees(), 0.25);

		var hybridNumber = new Single<>(0);
		var firstTree = treesBlock.getTree(Math.max(1, Math.min(getOptionFirstTree(), treesBlock.getNTrees())));
		var secondTree = treesBlock.getTree(Math.max(1, Math.min(getOptionSecondTree(), treesBlock.getNTrees())));

		if (isOptionRerootToMinimize()) {
			firstTree = new PhyloTree(firstTree);
			secondTree = new PhyloTree(secondTree);
			RerootByHybridNumber.apply(firstTree, secondTree, progress);
		}
		outputData.getTrees().addAll(ComputeHybridizationNetwork.apply(taxaBlock, firstTree, secondTree, progress, hybridNumber, isOptionOnlyOneNetwork(), isOptionTreeChildOnly(), isOptionCollapseTangles()));
		outputData.setReticulated(hybridNumber.get() > 0);

		if (outputData.getNTrees() == 0) {
			if (isOptionTreeChildOnly())
				Warnings.show("Autumn: no network to report: none of the networks computed is a tree-child network. Turn off the option TreeChildOnly to see them");
			else
				Warnings.show("Autumn: no network found");
		}

		for (var network : outputData.getTrees()) {
			for (var v : network.nodeStream().filter(network::isUnlabeledDiVertex).toList()) {
				network.delDivertex(v);
			}
		}

		if (outputData.getTrees().size() == 1) {
			NetworkUtils.setEdgeWeights(treesBlock.getTrees(), outputData.getTrees().get(0), true, 3000);
		}



		var taxa = BitSetUtils.union(BitSetUtils.asBitSet(firstTree.getTaxa()), BitSetUtils.asBitSet(secondTree.getTaxa()));
		outputData.setPartial(!taxa.equals(taxaBlock.getTaxaSet()));
		outputData.setRooted(true);
	}

	public int getOptionFirstTree() {
		return optionFirstTree.get();
	}

	public IntegerProperty optionFirstTreeProperty() {
		return optionFirstTree;
	}

	public void setOptionFirstTree(int optionFirstTree) {
		this.optionFirstTree.set(optionFirstTree);
	}

	public int getOptionSecondTree() {
		return optionSecondTree.get();
	}

	public IntegerProperty optionSecondTreeProperty() {
		return optionSecondTree;
	}

	public void setOptionSecondTree(int optionSecondTree) {
		this.optionSecondTree.set(optionSecondTree);
	}

	public boolean isOptionCollapseTangles() {
		return optionCollapseTangles.get();
	}

	public BooleanProperty optionCollapseTanglesProperty() {
		return optionCollapseTangles;
	}

	public void setOptionCollapseTangles(boolean value) {
		this.optionCollapseTangles.set(value);
	}

	public boolean isOptionRerootToMinimize() {
		return optionRerootToMinimize.get();
	}

	public BooleanProperty optionRerootToMinimizeProperty() {
		return optionRerootToMinimize;
	}

	public boolean isOptionOnlyOneNetwork() {
		return optionOnlyOneNetwork.get();
	}

	public BooleanProperty optionOnlyOneNetworkProperty() {
		return optionOnlyOneNetwork;
	}

	public void setOptionOnlyOneNetwork(boolean optionOnlyOneNetwork) {
		this.optionOnlyOneNetwork.set(optionOnlyOneNetwork);
	}

	public boolean isOptionTreeChildOnly() {
		return optionTreeChildOnly.get();
	}

	public BooleanProperty optionTreeChildOnlyProperty() {
		return optionTreeChildOnly;
	}

	public void setOptionTreeChildOnly(boolean optionTreeChildOnly) {
		this.optionTreeChildOnly.set(optionTreeChildOnly);
	}
}
