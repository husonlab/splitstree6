/*
 *  ComputeTreeLayout.java Copyright (C) 2024 Daniel H. Huson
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

import javafx.beans.property.StringProperty;
import javafx.geometry.Point2D;
import javafx.scene.Group;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Polygon;
import javafx.scene.text.Font;
import javafx.scene.text.Text;
import javafx.geometry.VPos;
import jloda.fx.control.RichTextLabel;
import jloda.fx.util.Icebergs;
import jloda.fx.util.DraggableUtils;
import jloda.fx.util.RunAfterAWhile;
import jloda.graph.Edge;
import jloda.graph.Node;
import jloda.graph.NodeArray;
import jloda.graph.NodeDoubleArray;
import jloda.phylo.CommentData;
import jloda.phylo.LSAUtils;
import jloda.phylo.PhyloTree;
import jloda.phylogeny.dolayout.NetworkDisplacementOptimization;
import jloda.phylogeny.layout.Averaging;
import jloda.phylogeny.layout.LayoutRootedPhylogeny;
import jloda.util.IteratorUtils;
import splitstree6.compute.autumn.Tangle;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * computes an embedding of a tree
 * Daniel Huson, 10.2021
 */
public class ComputeTreeLayout {
	/**
	 * compute a tree embedding
	 *
	 * @param tree          tree
	 * @param nTaxa         number of taxa
	 * @param taxonLabelMap taxon-id to label map, 1-based
	 * @param diagram       diagram type
	 * @param width         target width
	 * @param height        target height
	 * @param alignLabels   align labels in rectangular and circular phylograms
	 * @return groups and layout consumer
	 */
	public static Result apply(PhyloTree tree, int nTaxa, Function<Integer, StringProperty> taxonLabelMap, TreeDiagramType diagram, Averaging averaging,
							   LayoutRootedPhylogeny.Scaling cladogramScaling, double width, double height, boolean alignLabels, Map<Node, LabeledNodeShape> nodeShapeMap,
							   Map<Edge, LabeledEdgeShape> edgeShapeMap, boolean optimizeReticulationEdges, boolean reticulateEdgesAreSpecial, boolean useReticulateEdgeMultiplicities) {
		return apply(tree, nTaxa, taxonLabelMap, diagram, averaging, cladogramScaling, width, height, alignLabels, false, nodeShapeMap, edgeShapeMap, optimizeReticulationEdges, reticulateEdgesAreSpecial, useReticulateEdgeMultiplicities);
	}

	/**
	 * compute a tree embedding
	 *
	 * @param tree          tree
	 * @param nTaxa         number of taxa
	 * @param taxonLabelMap taxon-id to label map, 1-based
	 * @param diagram       diagram type
	 * @param width         target width
	 * @param height        target height
	 * @param alignLabels   align labels in rectangular and circular phylograms
	 * @param justifyLabels in rectangular, triangular and circular diagrams, let all leaf labels end at the same
	 *                      distance from the root, so that their ragged side faces the tree
	 * @return groups and layout consumer
	 */
	public static Result apply(PhyloTree tree, int nTaxa, Function<Integer, StringProperty> taxonLabelMap, TreeDiagramType diagram, Averaging averaging,
							   LayoutRootedPhylogeny.Scaling cladogramScaling, double width, double height, boolean alignLabels, boolean justifyLabels, Map<Node, LabeledNodeShape> nodeShapeMap,
							   Map<Edge, LabeledEdgeShape> edgeShapeMap, boolean optimizeReticulationEdges, boolean reticulateEdgesAreSpecial, boolean useReticulateEdgeMultiplicities) {
		if (tree.getNumberOfNodes() == 0)
			return new Result();

		if (nodeShapeMap != null)
			nodeShapeMap.clear();
		else
			nodeShapeMap = new HashMap<>();

		if (alignLabels && diagram != TreeDiagramType.RectangularPhylogram && diagram != TreeDiagramType.CircularPhylogram)
			alignLabels = false; // can't or don't need to, align labels in all other cases
		if (diagram == TreeDiagramType.RadialPhylogram || diagram == TreeDiagramType.RadialCladogram)
			justifyLabels = false; // radial labels are placed around the tree, there is no common side to justify to
		if (justifyLabels)
			alignLabels = true; // justified labels are connected to their nodes

		//parentPlacement = ParentPlacement.LeafAverage;

		var dimensions = LayoutUtils.computeFontHeightGraphWidthHeight(nTaxa, taxonLabelMap, tree, diagram.isRadialOrCircular(), width, height);

		var labelGap = dimensions.fontHeight() + 1;

		final NodeDoubleArray nodeAngleMap = tree.newNodeDoubleArray();
		final NodeArray<Point2D> nodePointMap = tree.newNodeArray();

		if (optimizeReticulationEdges && tree.hasReticulateEdges()) {
				LSAUtils.setLSAChildrenAndTransfersMap(tree);
				var reticulateMap = new HashMap<Node, List<Node>>();
				var multiplicityMap=new HashMap<Node,HashMap<Node,Integer>>();
				for (var e : tree.edges()) {
					if (tree.isReticulateEdge(e) && !tree.isTransferAcceptorEdge(e)) {
						var multiplicity=1;
						if(useReticulateEdgeMultiplicities && tree.getData(e) instanceof CommentData data) {
							var trees=data.getIntSetValue("TT");
							if (trees.isPresent()) {
								multiplicity=Math.max(1,trees.get().cardinality());
							}
						}
						reticulateMap.computeIfAbsent(e.getSource(), k -> new ArrayList<>()).add(e.getTarget());
						multiplicityMap.computeIfAbsent(e.getSource(),k->new HashMap<>()).put(e.getTarget(),multiplicity);
						reticulateMap.computeIfAbsent(e.getTarget(), k -> new ArrayList<>()).add(e.getSource());
						multiplicityMap.computeIfAbsent(e.getTarget(),k->new HashMap<>()).put(e.getSource(),multiplicity);
					}
				}
				var result = NetworkDisplacementOptimization.apply(tree.getRoot(), tree.getLSAChildrenMap()::get, reticulateMap::get,(v,w)->multiplicityMap.get(v).get(w),diagram.isRadialOrCircular(),new Random(666), () -> false);
				tree.getLSAChildrenMap().clear();
				tree.getLSAChildrenMap().putAll(result);
				optimizeReticulationEdges = false;
		}

		LayoutRootedPhylogeny.Layout layout = null;
		LayoutRootedPhylogeny.Scaling scalingChoice = null;

		switch (diagram) {
			case RectangularPhylogram -> {
				layout = LayoutRootedPhylogeny.Layout.Rectangular;
				scalingChoice = LayoutRootedPhylogeny.Scaling.ToScale;
			}
			case RectangularCladogram -> {
				layout = LayoutRootedPhylogeny.Layout.Rectangular;
				scalingChoice = cladogramScaling;
			}
			case TriangularCladogram -> {
				layout = LayoutRootedPhylogeny.Layout.Triangular;
				scalingChoice = LayoutRootedPhylogeny.Scaling.LateBranching;
			}
			case RadialPhylogram -> {
				layout = LayoutRootedPhylogeny.Layout.Radial;
				scalingChoice = LayoutRootedPhylogeny.Scaling.ToScale;
			}
			case RadialCladogram -> {
				layout = LayoutRootedPhylogeny.Layout.Radial;
				scalingChoice = cladogramScaling;
			}
			case CircularCladogram -> {
				layout = LayoutRootedPhylogeny.Layout.Circular;
				scalingChoice = cladogramScaling;
			}
			case CircularPhylogram -> {
				layout = LayoutRootedPhylogeny.Layout.Circular;
				scalingChoice = LayoutRootedPhylogeny.Scaling.ToScale;
			}
		}

		splitstree6.layout.tree.LayoutRootedPhylogeny.apply(tree, layout, scalingChoice, averaging, optimizeReticulationEdges, new Random(666), nodeAngleMap, nodePointMap);

		var unitLengthX = LayoutUtils.normalize(dimensions.width(), dimensions.height(), nodePointMap, diagram.isRadialOrCircular());

		assert (Math.abs(nodePointMap.get(tree.getRoot()).getX()) < 0.000001);
		assert (Math.abs(nodePointMap.get(tree.getRoot()).getY()) < 0.000001);

		var nodeGroup = new Group();
		var otherLabelsGroup = new Group();
		var taxonLabelsGroup = new Group();
		var edgeGroup = new Group();

		nodeShapeMap.clear();
		for (var v : tree.nodes()) {
			var isTangle = Tangle.isTangleNode(tree, v);
			var shape = (isTangle ? createTangleShape(v, nodePointMap, diagram) : new Circle(tree.isLsaLeaf(v) || tree.getRoot() == v ? 1 : 0.5));
			var label = (isTangle ? null : LayoutUtils.getLabel(taxonLabelMap, tree, v)); // a tangle shows its h inside the triangle, no text label

			var nodeShape = new LabeledNodeShape(label, shape);
			if (isTangle)
				decorateTangleShape(nodeShape, (Polygon) shape, Tangle.parseH(tree.getLabel(v)) + "," + Tangle.parseK(tree.getLabel(v)));
			// a taxon whose mark is meant as its node (node="true" in the mark) is drawn as that mark
			LabeledNodeShape.useNodeMark(nodeShape, label, () -> new Circle(tree.isLsaLeaf(v) || tree.getRoot() == v ? 1 : 0.5), Icebergs.enabled());
			nodeGroup.getChildren().add(nodeShape);
			nodeShapeMap.put(v, nodeShape);

			var point = nodePointMap.get(v);

			if (point != null) {
				nodeShape.setTranslateX(point.getX());
				nodeShape.setTranslateY(point.getY());

				if (label != null) {
					label.setScale(dimensions.fontHeight() / RichTextLabel.getDefaultFont().getSize());
					label.applyCss();
					var taxonId = IteratorUtils.getFirst(tree.getTaxa(v));
					if (taxonId != null) {
						taxonLabelsGroup.getChildren().add(label);
						nodeShape.setUserData(taxonId);
					} else {
						otherLabelsGroup.getChildren().add(label);
						DraggableUtils.setupDragMouseLayout(label);
					}
				}
			}
		}

		if (diagram == TreeDiagramType.CircularCladogram || diagram == TreeDiagramType.CircularPhylogram) {
			CreateEdges.apply(tree, nodeShapeMap, edgeShapeMap, CreateEdges.Type.Circular, reticulateEdgesAreSpecial);
		} else if (diagram == TreeDiagramType.TriangularCladogram || diagram == TreeDiagramType.RadialPhylogram || diagram == TreeDiagramType.RadialCladogram) {
			CreateEdges.apply(tree, nodeShapeMap, edgeShapeMap, CreateEdges.Type.Straight, reticulateEdgesAreSpecial);
		} else { // if (diagram == TreePane.TreeDiagramType.Rectangular) {
			CreateEdges.apply(tree, nodeShapeMap, edgeShapeMap, CreateEdges.Type.Rectangular, reticulateEdgesAreSpecial);
		}
		edgeGroup.getChildren().addAll(edgeShapeMap.values());

		otherLabelsGroup.getChildren().addAll(edgeShapeMap.values().stream().filter(LabeledEdgeShape::hasLabel).map(LabeledEdgeShape::getLabel).toList());

		var labelConnectorGroup = alignLabels ? new Group() : null;

		SetupRadialLabelLayout layoutLabelsRadialPhylogram = null;

		switch (diagram) {
			case CircularPhylogram, CircularCladogram ->
					LayoutLabelsCircular.apply(tree, nodeShapeMap, nodeAngleMap, labelGap, labelConnectorGroup, justifyLabels);
			case RadialPhylogram, RadialCladogram -> {
				var layouter = new SetupRadialLabelLayout(tree, nodeShapeMap, nodeAngleMap, labelGap);
				layoutLabelsRadialPhylogram = layouter;
				RunAfterAWhile.applyInFXThread(layouter, () -> layouter.accept(LayoutOrientation.Rotate0Deg));
			}
			default -> LayoutLabelsRectangular.apply(tree, nodeShapeMap, labelGap, labelConnectorGroup, justifyLabels);
		}
		return new Result(labelConnectorGroup, edgeGroup, nodeGroup, otherLabelsGroup, taxonLabelsGroup, layoutLabelsRadialPhylogram, unitLengthX);
	}

	/**
	 * a tangle node is drawn as a triangle with its apex toward the parent and its base toward the children
	 */
	private static Polygon createTangleShape(Node v, NodeArray<Point2D> nodePointMap, TreeDiagramType diagram) {
		var size = TANGLE_SIZE;
		var point = nodePointMap.get(v);
		var toward = new Point2D(-1, 0); // rectangular and triangular layouts: the parent lies to the left
		if (diagram.isRadialOrCircular() && point != null) {
			if (diagram == TreeDiagramType.RadialPhylogram || diagram == TreeDiagramType.RadialCladogram) {
				var parent = (v.getInDegree() > 0 ? nodePointMap.get(v.getFirstInEdge().getSource()) : null);
				if (parent != null)
					toward = parent.subtract(point);
			} else
				toward = point.multiply(-1); // circular: the root is at the center
			toward = (toward.magnitude() > 0.000001 ? toward.normalize() : new Point2D(-1, 0));
		}
		var dx = toward.getX();
		var dy = toward.getY();
		// apex at distance size toward the parent, base at distance size toward the children, base width 2*size
		return new Polygon(size * dx, size * dy, -size * dx - size * dy, -size * dy + size * dx, -size * dx + size * dy, -size * dy - size * dx);
	}

	private static final double TANGLE_SIZE = 11.0;

	/**
	 * a tangle triangle is hollow, to tell it from a collapsed subtree, and shows its h,k inside
	 */
	private static void decorateTangleShape(LabeledNodeShape nodeShape, Polygon triangle, String hk) {
		triangle.getStyleClass().setAll("graph-node-hollow");
		var text = new Text(hk);
		text.setFont(Font.font(0.7 * TANGLE_SIZE));
		text.setTextOrigin(VPos.CENTER);
		text.fillProperty().bind(triangle.strokeProperty());
		text.setMouseTransparent(true);
		// the centroid of the triangle lies a third of the way from the node point toward the base
		var points = triangle.getPoints();
		var apexX = points.get(0);
		var apexY = points.get(1);
		var centroidX = -apexX / 3;
		var centroidY = -apexY / 3;
		text.setX(centroidX - text.getLayoutBounds().getWidth() / 2);
		text.setY(centroidY);
		nodeShape.getChildren().add(text);
	}

	public record Result(Group labelConnectors, Group edges, Group nodes, Group otherLabels, Group taxonLabels,
						 Consumer<LayoutOrientation> layoutOrientationConsumer, double unitLengthX) {

		public Group getAllAsGroup() {
			var group = new Group();
			if (labelConnectors != null)
				group.getChildren().add(labelConnectors);
			if (edges != null)
				group.getChildren().add(edges);
			if (nodes != null)
				group.getChildren().add(nodes);
			if (otherLabels != null)
				group.getChildren().add(otherLabels);
			if (taxonLabels != null)
				group.getChildren().add(taxonLabels);
			return group;
		}

		public Result() {
			this(null, null, null, null, null, null, 1.0);
		}
	}

}

