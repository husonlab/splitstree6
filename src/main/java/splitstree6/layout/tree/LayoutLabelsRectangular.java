/*
 *  LayoutLabelsRectangular.java Copyright (C) 2024 Daniel H. Huson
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

package splitstree6.layout.tree;

import javafx.beans.InvalidationListener;
import javafx.beans.Observable;
import javafx.beans.binding.Bindings;
import javafx.beans.binding.DoubleBinding;
import javafx.scene.Group;
import jloda.graph.Node;
import jloda.phylo.PhyloTree;

import java.util.Map;

/**
 * create node labels for a rectangular layout
 * Daniel Huson, 12.2021
 */
public class LayoutLabelsRectangular {

	public static void apply(PhyloTree tree, Map<Node, LabeledNodeShape> nodeShapeMap, double labelGap, Group labelConnectors) {
		apply(tree, nodeShapeMap, labelGap, labelConnectors, false);
	}

	/**
	 * create node labels for a rectangular layout
	 *
	 * @param justifyLabels if set, the labels of all leaves end at the same x-coordinate, so that the ragged side of
	 *                      the labels faces the tree. This requires label connectors.
	 */
	public static void apply(PhyloTree tree, Map<Node, LabeledNodeShape> nodeShapeMap, double labelGap, Group labelConnectors, boolean justifyLabels) {
		var alignLabels = (labelConnectors != null);
		justifyLabels = justifyLabels && alignLabels;

		// where all justified labels end, less the gap: the smallest x-coordinate at which no label starts closer than the
		// gap to its own leaf, so that the shortest connector is as short as can be. This is lazy: a change of any leaf
		// position or label width invalidates it once, and it is computed again only when a label position is next asked for
		final DoubleBinding labelEnd;
		if (justifyLabels) {
			var leafShapes = tree.nodeStream().filter(tree::isLsaLeaf).map(nodeShapeMap::get).filter(s -> s.getLabel() != null).toList();
			labelEnd = Bindings.createDoubleBinding(() -> leafShapes.stream().mapToDouble(s -> s.getTranslateX() + s.getLabel().getWidth()).max().orElse(0),
					leafShapes.stream().flatMap(s -> java.util.stream.Stream.of(s.translateXProperty(), s.getLabel().widthProperty())).toArray(Observable[]::new));
		} else {
			labelEnd = null;
		}

		for (var v : tree.nodes()) {
			var shape = nodeShapeMap.get(v);
			var label = shape.getLabel();
			if (label != null) {
				label.setAnchor(shape);
				if (justifyLabels && tree.isLsaLeaf(v)) {
					label.translateXProperty().bind(Bindings.createDoubleBinding(() -> labelEnd.get() + labelGap - label.getWidth(), labelEnd, label.widthProperty()));
					label.translateYProperty().bind(shape.translateYProperty().subtract(label.heightProperty().multiply(0.5)));

					var labelConnector = new LabelConnector();
					labelConnectors.getChildren().add(labelConnector);
					labelConnector.startXProperty().bind(shape.translateXProperty().add(0.5 * labelGap));
					labelConnector.endXProperty().bind(label.translateXProperty().subtract(0.5 * labelGap));
					labelConnector.startYProperty().bind(shape.translateYProperty());
					labelConnector.endYProperty().bind(shape.translateYProperty());
					labelConnector.visibleProperty().bind(labelConnector.endXProperty().greaterThan(labelConnector.startXProperty()).and(label.widthProperty().greaterThan(0)));
					continue;
				}
				LabelConnector labelConnector;
				if (alignLabels) {
					labelConnector = new LabelConnector();
					labelConnectors.getChildren().add(labelConnector);
				} else labelConnector = null;

				InvalidationListener invalidationListener = a -> {
					if (label.getWidth() > 0 && label.getHeight() > 0) {
						if (tree.isLsaLeaf(v)) {
							double max0;
							if (alignLabels) {
								max0 = tree.nodeStream().mapToDouble(u -> nodeShapeMap.get(u).getTranslateX()).max().orElse(0);
							} else {
								max0 = Double.MIN_VALUE;
							}

							var add = (max0 > Double.MIN_VALUE ? max0 - shape.getTranslateX() : 0) + labelGap;
							label.translateXProperty().bind(shape.translateXProperty().add(add));
							if (alignLabels) {
								if (add > labelGap) {
									labelConnector.setVisible(true);
									labelConnector.update(shape.getTranslateX() + 0.5 * labelGap, shape.getTranslateY(), shape.getTranslateX() + add - 0.5 * labelGap, shape.getTranslateY());
								} else
									labelConnector.setVisible(false);
							}
						} else {
							label.translateXProperty().bind(shape.translateXProperty().add(labelGap));
						}
						label.translateYProperty().bind(shape.translateYProperty().subtract(0.5 * label.getHeight()));
					}
				};
				label.widthProperty().addListener(invalidationListener);
				label.heightProperty().addListener(invalidationListener);
				shape.translateXProperty().addListener(invalidationListener);
				shape.translateYProperty().addListener(invalidationListener);
			}
		}
	}
}
