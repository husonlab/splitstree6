/*
 *  LayoutLabelsCircular.java Copyright (C) 2024 Daniel H. Huson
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
import javafx.geometry.Point2D;
import javafx.scene.Group;
import jloda.fx.util.GeometryUtilsFX;
import jloda.graph.Node;
import jloda.phylo.PhyloTree;

import java.util.Map;

/**
 * create labels for a circular layout
 * Daniel Huson, 12.2021
 */
public class LayoutLabelsCircular {

	public static void apply(PhyloTree tree, Map<Node, LabeledNodeShape> nodeShapeMap, Map<Node, Double> nodeAngleMap,
							 double labelGap, Group labelConnectors) {
		apply(tree, nodeShapeMap, nodeAngleMap, labelGap, labelConnectors, false);
	}

	/**
	 * create labels for a circular layout
	 *
	 * @param justifyLabels if set, the labels of all leaves end on the same circle, so that the ragged side of the
	 *                      labels faces the tree. This requires label connectors.
	 */
	public static void apply(PhyloTree tree, Map<Node, LabeledNodeShape> nodeShapeMap, Map<Node, Double> nodeAngleMap,
							 double labelGap, Group labelConnectors, boolean justifyLabels) {

		var alignLabels = (labelConnectors != null);
		justifyLabels = justifyLabels && alignLabels;

		// the radius at which all justified labels end, less the gap: the smallest at which no label starts closer than
		// the gap to its own leaf, so that the shortest connector is as short as can be. This is lazy: a change of any
		// leaf position or label width invalidates it once, and it is computed again only when a label position is next asked for
		final DoubleBinding labelEnd;
		if (justifyLabels) {
			var leafShapes = tree.nodeStream().filter(Node::isLeaf).map(nodeShapeMap::get).filter(s -> s.getLabel() != null).toList();
			labelEnd = Bindings.createDoubleBinding(() -> leafShapes.stream().mapToDouble(s -> GeometryUtilsFX.magnitude(s.getTranslateX(), s.getTranslateY()) + s.getLabel().getWidth()).max().orElse(0),
					leafShapes.stream().flatMap(s -> java.util.stream.Stream.of(s.translateXProperty(), s.translateYProperty(), s.getLabel().widthProperty())).toArray(Observable[]::new));
		} else {
			labelEnd = null;
		}

		for (var v : tree.nodes()) {
			var shape = nodeShapeMap.get(v);
			var label = shape.getLabel();
			if (label != null) {
				if (justifyLabels && v.isLeaf()) {
					final double angle = computeAngle(v, nodeShapeMap, nodeAngleMap);
					final double cos = Math.cos(GeometryUtilsFX.deg2rad(angle));
					final double sin = Math.sin(GeometryUtilsFX.deg2rad(angle));
					// distance from the node to where the label starts:
					var add = Bindings.createDoubleBinding(() -> labelEnd.get() - GeometryUtilsFX.magnitude(shape.getTranslateX(), shape.getTranslateY()) + labelGap - label.getWidth(),
							labelEnd, label.widthProperty(), shape.translateXProperty(), shape.translateYProperty());
					label.translateXProperty().bind(Bindings.createDoubleBinding(() -> shape.getTranslateX() - 0.5 * label.getWidth() + cos * (add.get() + 0.5 * label.getWidth()),
							add, shape.translateXProperty(), label.widthProperty()));
					label.translateYProperty().bind(Bindings.createDoubleBinding(() -> shape.getTranslateY() - 0.5 * label.getHeight() + sin * (add.get() + 0.5 * label.getWidth()),
							add, shape.translateYProperty(), label.widthProperty(), label.heightProperty()));

					var labelConnector = new LabelConnector();
					labelConnectors.getChildren().add(labelConnector);
					labelConnector.startXProperty().bind(shape.translateXProperty().add(cos * 0.5 * labelGap));
					labelConnector.startYProperty().bind(shape.translateYProperty().add(sin * 0.5 * labelGap));
					labelConnector.endXProperty().bind(Bindings.createDoubleBinding(() -> shape.getTranslateX() + cos * (add.get() - 0.5 * labelGap), add, shape.translateXProperty()));
					labelConnector.endYProperty().bind(Bindings.createDoubleBinding(() -> shape.getTranslateY() + sin * (add.get() - 0.5 * labelGap), add, shape.translateYProperty()));
					labelConnector.visibleProperty().bind(add.greaterThan(labelGap).and(label.widthProperty().greaterThan(0)));

					InvalidationListener sizeListener = a -> {
						if (label.getWidth() > 0 && label.getHeight() > 0) {
							label.setAnchor(shape);
							label.setRotate(angle);
							label.ensureUpright();
						}
					};
					label.widthProperty().addListener(sizeListener);
					label.heightProperty().addListener(sizeListener);
					continue;
				}
				LabelConnector labelConnector;
				if (alignLabels) {
					labelConnector = new LabelConnector();
					labelConnectors.getChildren().add(labelConnector);
				} else labelConnector = null;

				InvalidationListener invalidationListener = a -> {
					if (label.getWidth() > 0 && label.getHeight() > 0) {
						final double maxRadius;
						if (alignLabels) {
							maxRadius = tree.nodeStream().map(nodeShapeMap::get).mapToDouble(s -> GeometryUtilsFX.magnitude(s.getTranslateX(), s.getTranslateY())).max().orElse(0);
						} else
							maxRadius = Double.MIN_VALUE;

						var angle = nodeAngleMap.get(v);
						if (angle == null) {
							if (v.getParent() != null) {
								var vPoint = new Point2D(shape.getTranslateX(), shape.getTranslateY());
								var w = v.getParent();
								var wPoint = new Point2D(nodeShapeMap.get(w).getTranslateX(), nodeShapeMap.get(w).getTranslateY());
								while (vPoint.distance(wPoint) == 0 && w.getParent() != null) {
									w = w.getParent();
									wPoint = new Point2D(nodeShapeMap.get(w).getTranslateX(), nodeShapeMap.get(w).getTranslateY());
								}
								angle = GeometryUtilsFX.computeAngle(shape.getTranslateX() - wPoint.getX(), shape.getTranslateY() - wPoint.getY());
							} else
								angle = 0.0;
						}
						var add = v.isLeaf() ? (maxRadius > Double.MIN_VALUE ? maxRadius - GeometryUtilsFX.magnitude(shape.getTranslateX(), shape.getTranslateY()) : 0) : -10;

						var offset = GeometryUtilsFX.translateByAngle(0, 0, angle, add + labelGap + 0.5 * label.getWidth());
						label.translateXProperty().bind(shape.translateXProperty().add(-0.5 * label.getWidth() + offset.getX()));
						label.translateYProperty().bind(shape.translateYProperty().add(-0.5 * label.getHeight() + offset.getY()));

						//label.setTranslateX(shape.getTranslateX() - 0.5 * label.getWidth() + offset.getX());
						//label.setTranslateY(shape.getTranslateY() - 0.5 * label.getHeight() + offset.getY())

						if (alignLabels) {
							if (add > labelGap) {
								labelConnector.setVisible(true);
								var offset1 = GeometryUtilsFX.translateByAngle(0, 0, angle, 0.5 * labelGap);
								var offset2 = GeometryUtilsFX.translateByAngle(0, 0, angle, add + 0.5 * labelGap);
								labelConnector.update(shape.getTranslateX() + offset1.getX(), shape.getTranslateY() + offset1.getY(), shape.getTranslateX() + offset2.getX(), shape.getTranslateY() + offset2.getY());
							} else
								labelConnector.setVisible(false);
						}
						label.setAnchor(shape);
						label.setRotate(angle);
						label.ensureUpright();
					}
				};
				label.widthProperty().addListener(invalidationListener);
				label.heightProperty().addListener(invalidationListener);
				shape.translateXProperty().addListener(invalidationListener);
				shape.translateYProperty().addListener(invalidationListener);

			}
		}
	}

	/**
	 * the angle at which the label of a node is drawn
	 */
	private static double computeAngle(Node v, Map<Node, LabeledNodeShape> nodeShapeMap, Map<Node, Double> nodeAngleMap) {
		var angle = nodeAngleMap.get(v);
		if (angle == null) {
			var shape = nodeShapeMap.get(v);
			if (v.getParent() != null) {
				var vPoint = new Point2D(shape.getTranslateX(), shape.getTranslateY());
				var w = v.getParent();
				var wPoint = new Point2D(nodeShapeMap.get(w).getTranslateX(), nodeShapeMap.get(w).getTranslateY());
				while (vPoint.distance(wPoint) == 0 && w.getParent() != null) {
					w = w.getParent();
					wPoint = new Point2D(nodeShapeMap.get(w).getTranslateX(), nodeShapeMap.get(w).getTranslateY());
				}
				angle = GeometryUtilsFX.computeAngle(shape.getTranslateX() - wPoint.getX(), shape.getTranslateY() - wPoint.getY());
			} else
				angle = 0.0;
		}
		return angle;
	}
}
