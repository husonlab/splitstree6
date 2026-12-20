/*
 *  InteractionSetup.java Copyright (C) 2024 Daniel H. Huson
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

package splitstree6.view.network;

import javafx.application.Platform;
import javafx.beans.property.ObjectProperty;
import javafx.collections.SetChangeListener;
import javafx.geometry.Point2D;
import javafx.scene.Group;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.layout.Pane;
import javafx.stage.Stage;
import jloda.fx.control.RichTextLabel;
import jloda.fx.selection.SelectionModel;
import jloda.fx.undo.UndoManager;
import jloda.fx.util.BasicFX;
import jloda.fx.util.ProgramProperties;
import jloda.fx.util.RunAfterAWhile;
import jloda.fx.util.SelectionEffectBlue;
import jloda.graph.Edge;
import jloda.graph.GraphTraversals;
import jloda.graph.Node;
import jloda.phylo.PhyloGraph;
import jloda.util.BitSetUtils;
import jloda.util.SetUtils;
import jloda.util.Single;
import splitstree6.data.parts.Taxon;
import splitstree6.layout.tree.LabeledEdgeShape;
import splitstree6.layout.tree.LabeledNodeShape;
import splitstree6.view.utils.NodeLabelDialog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleSupplier;
import java.util.function.Function;

/**
 * network mouse interaction setup
 * Daniel Huson, 4.2022
 */
public class InteractionSetup {

	private final Stage stage;

	private final UndoManager undoManager;
	private final ObjectProperty<String[]> edits;

	private static double mouseDownX;
	private static double mouseDownY;

	private final SelectionModel<Taxon> taxonSelectionModel;

	private final SelectionModel<Node> nodeSelectionModel;
	private final SelectionModel<Edge> edgeSelectionModel;

	private final SetChangeListener<Taxon> taxonSelectionListener;

	private Map<Node, LabeledNodeShape> nodeShapeMap;
	private Map<Edge, LabeledEdgeShape> edgeShapeMap;

	private final NetworkGrid grid;

	private final DoubleSupplier zoomFactor;

	/**
	 * constructor
	 */
	public InteractionSetup(Stage stage, Pane pane, UndoManager undoManager, ObjectProperty<String[]> edits,
							Function<Integer, Taxon> idTaxonMap,
							SelectionModel<Node> nodeSelectionModel,
							SelectionModel<Edge> edgeSelectionModel,
							SelectionModel<Taxon> taxonSelectionModel, NetworkGrid grid, DoubleSupplier zoomFactor) {
		this.stage = stage;
		this.edits = edits;
		this.undoManager = undoManager;
		this.nodeSelectionModel = nodeSelectionModel;
		this.edgeSelectionModel = edgeSelectionModel;
		this.grid = grid;
		this.zoomFactor = zoomFactor;

		this.taxonSelectionModel = taxonSelectionModel;

		pane.setOnMouseClicked(e -> {
			if (e.isStillSincePress() && !e.isShiftDown()) {
				Platform.runLater(nodeSelectionModel::clearSelection);
				Platform.runLater(edgeSelectionModel::clearSelection);
				Platform.runLater(taxonSelectionModel::clearSelection);

				for (var textField : BasicFX.getAllRecursively(pane, TextField.class)) {
					if (textField.getParent() instanceof Group group && textField.getUserData() == null) {
						Platform.runLater(() -> group.getChildren().remove(textField));
					}
				}
				e.consume();
			}
		});

		var inUpdate = new Single<>(false);

		taxonSelectionListener = e -> {
			if (!inUpdate.get()) {
				inUpdate.set(true);
				try {
					if (e.wasAdded()) {
						var taxon = e.getElementAdded();
						if (nodeShapeMap != null) {
							for (var entry : nodeShapeMap.entrySet()) {
								var node = entry.getKey();
								var shape = entry.getValue();
								if (shape.getTaxa() != null) {
									for (var t : BitSetUtils.members(shape.getTaxa())) {
										if (idTaxonMap.apply(t).equals(taxon)) {
											// not sure why this is necessary, without, selection can flicker
											RunAfterAWhile.applyInFXThread(shape, () -> nodeSelectionModel.select(node));
											return;
										}
									}
								}
							}
						}
					} else if (e.wasRemoved()) {
						var taxon = e.getElementRemoved();
						if (nodeShapeMap != null) {
							for (var entry : nodeShapeMap.entrySet()) {
								var node = entry.getKey();
								var shape = entry.getValue();
								if (shape.getTaxa() != null) {
									for (var t : BitSetUtils.members(shape.getTaxa())) {
										if (idTaxonMap.apply(t) != null && idTaxonMap.apply(t).equals(taxon)) {
											// not sure why this is necessary, without, selection can flicker
											RunAfterAWhile.applyInFXThread(shape, () -> nodeSelectionModel.clearSelection(node));
											return;
										}
									}
								}
							}
						}
					}
				} finally {
					inUpdate.set(false);
				}
			}
		};
		taxonSelectionModel.getSelectedItems().addListener(taxonSelectionListener);

		nodeSelectionModel.getSelectedItems().addListener((SetChangeListener<? super Node>) e -> {

			if (e.wasAdded()) {
				var shape = nodeShapeMap.get(e.getElementAdded());
				if (shape != null) {
					shape.setEffect(SelectionEffectBlue.getInstance());
					if (shape.getShape() != null)
						shape.getShape().setEffect(SelectionEffectBlue.getInstance());
					if (shape.getLabel() != null)
						shape.getLabel().setEffect(SelectionEffectBlue.getInstance());

					if (!inUpdate.get()) {
						try {
							inUpdate.set(true);
							if (shape.getTaxa() != null) {
								Platform.runLater(() -> {
									if (shape.getTaxa() != null)
										taxonSelectionModel.getSelectedItems().addAll(BitSetUtils.asList(shape.getTaxa()).stream().map(idTaxonMap).toList());
								});
							}
						} finally {
							inUpdate.set(false);
						}
					}
				}
			}
			if (e.wasRemoved()) {
				var shape = nodeShapeMap.get(e.getElementRemoved());
				if (shape != null) {
					shape.setEffect(null);
					if (shape.getShape() != null)
						shape.getShape().setEffect(null);
					if (shape.getLabel() != null)
						shape.getLabel().setEffect(null);

					if (!inUpdate.get()) {
						try {
							inUpdate.set(true);
							if (shape.getTaxa() != null) {

								Platform.runLater(() -> {
									if (shape.getTaxa() != null)
										taxonSelectionModel.getSelectedItems().removeAll(BitSetUtils.asList(shape.getTaxa()).stream().map(idTaxonMap).toList());
								});
							}
						} finally {
							inUpdate.set(false);
						}
					}
				}
			}
		});

		edgeSelectionModel.getSelectedItems().addListener((SetChangeListener<? super Edge>) c -> {
			if (edgeShapeMap != null) {
				if (c.wasAdded()) {
					var shape = edgeShapeMap.get(c.getElementAdded());
					if (shape != null)
						shape.setEffect(SelectionEffectBlue.getInstance());
				}
				if (c.wasRemoved()) {
					var shape = edgeShapeMap.get(c.getElementRemoved());
					if (shape != null)
						shape.setEffect(null);
				}
			}
		});

	}

	/**
	 * records the position of a node that has moved, and with it the positions of all nodes that have none yet:
	 * a node without a saved position is placed by the layout again when the file is opened, and that layout is
	 * fitted to the window and need not come out as before
	 */
	private void recordPosition(Node node, LabeledNodeShape shape) {
		var updated = NetworkEdits.addTranslateNodeEdits(edits.get(), List.of(node), shape.getTranslateX(), shape.getTranslateY());
		edits.set(NetworkEdits.addMissingNodePositions(updated, nodeShapeMap));
	}

	/**
	 * records the position of a node's label as its offset from the node, and, if asked, the positions of all
	 * labels that have none yet
	 */
	private void recordLabelPosition(Node node, boolean withMissing) {
		var updated = NetworkEdits.addLabelPositionEdits(edits.get(), nodeShapeMap, List.of(node));
		edits.set(withMissing ? NetworkEdits.addMissingLabelPositions(updated, nodeShapeMap) : updated);
	}

	/**
	 * setup network mouse interaction
	 */
	public void apply(Map<Integer, RichTextLabel> taxonLabelMap, Map<Node, LabeledNodeShape> nodeShapeMap, Map<Edge, LabeledEdgeShape> edgeShapeMap, Function<Integer, Taxon> idTaxonMap, Function<Taxon, Integer> taxonIdMap) {
		this.nodeShapeMap = nodeShapeMap;
		this.edgeShapeMap = edgeShapeMap;

		for (var node : nodeShapeMap.keySet()) {
			var shape = nodeShapeMap.get(node);
			shape.translateXProperty().addListener((v, o, n) -> recordPosition(node, shape));
			shape.translateYProperty().addListener((v, o, n) -> recordPosition(node, shape));

			var start = new Single<Point2D>();

			// the nodes being moved, each with the position it had when the mouse went down
			var startPositions = new HashMap<Group, Point2D>();

			shape.setOnMousePressed(e -> {
				start.set(new Point2D(e.getScreenX(), e.getScreenY()));

				// a drag moves the selected nodes, but only when it starts on one of them: dragging an unselected
				// node does nothing
				startPositions.clear();
				if (nodeSelectionModel.isSelected(node)) {
					for (var anode : nodeSelectionModel.getSelectedItems()) {
						var one = nodeShapeMap.get(anode);
						if (one != null)
							startPositions.put(one, new Point2D(one.getTranslateX(), one.getTranslateY()));
					}
				}
				e.consume();
			});
			if (shape.hasLabel())
				shape.getLabel().setOnMouseClicked(shape.getOnMouseClicked());
			shape.setOnMouseDragged(e -> {
				if (startPositions.containsKey(shape)) {
					var delta = new Point2D(e.getScreenX(), e.getScreenY()).subtract(start.get());
					if (e.isShiftDown() && startPositions.size() == 1 && node.getDegree() == 1) {
						// shift-drag of a leaf: the leaf keeps the length of its edge and moves on the circle around its
						// neighbour, towards the mouse; the grid is not used
						var neighbour = nodeShapeMap.get(node.getFirstAdjacentEdge().getOpposite(node));
						if (neighbour != null) {
							var center = new Point2D(neighbour.getTranslateX(), neighbour.getTranslateY());
							var from = startPositions.get(shape);
							var direction = from.add(delta).subtract(center);
							if (direction.magnitude() > 0) {
								var target = center.add(direction.normalize().multiply(from.distance(center)));
								shape.setTranslateX(target.getX());
								shape.setTranslateY(target.getY());
							}
							e.consume();
							return;
						}
					}
					if (grid.isSnap()) {
						// in grid steps: the grabbed node goes to the grid point nearest the mouse, and the other
						// selected nodes keep their offsets to it
						var from = startPositions.get(shape);
						delta = grid.snap(from.add(delta)).subtract(from);
					}
					for (var entry : startPositions.entrySet()) {
						entry.getKey().setTranslateX(entry.getValue().getX() + delta.getX());
						entry.getKey().setTranslateY(entry.getValue().getY() + delta.getY());
					}
				}
				e.consume();
			});
			shape.setOnMouseReleased(e -> {
				if (startPositions.containsKey(shape) && !e.isStillSincePress()) {
					var moved = new ArrayList<>(startPositions.keySet());
					// the distance the nodes actually moved, which on the grid is not the distance the mouse moved
					var dx = shape.getTranslateX() - startPositions.get(shape).getX();
					var dy = shape.getTranslateY() - startPositions.get(shape).getY();
					if (dx != 0 || dy != 0) {
						// zooming is not recorded for undo and scales the node positions about the origin, so a move
						// that is undone or redone after a zoom is one of the distance scaled likewise
						var zoom = zoomFactor.getAsDouble();
						undoManager.add("move nodes",
								() -> {
									var factor = zoomFactor.getAsDouble() / zoom;
									for (var one : moved) {
										one.setTranslateX(one.getTranslateX() - factor * dx);
										one.setTranslateY(one.getTranslateY() - factor * dy);
									}
								},
								() -> {
									var factor = zoomFactor.getAsDouble() / zoom;
									for (var one : moved) {
										one.setTranslateX(one.getTranslateX() + factor * dx);
										one.setTranslateY(one.getTranslateY() + factor * dy);
									}
								});
					}
				}
				e.consume();
			});
		}

		for (var entry : nodeShapeMap.entrySet()) {
			var v = entry.getKey();
			var shape = entry.getValue();
			shape.setOnMouseClicked(e -> {
				if (e.isStillSincePress()) {
					// shift or the shortcut key toggles the node, as a click on its label does; a plain click selects it alone
					if (e.isShiftDown() || e.isShortcutDown())
						nodeSelectionModel.toggleSelection(v);
					else {
						if (ProgramProperties.isDesktop())
							nodeSelectionModel.clearSelection();
						nodeSelectionModel.select(v);
					}
					e.consume();
				}
			});
		}

		var graphOptional = nodeShapeMap.keySet().stream().filter(v -> v.getOwner() != null).map(v -> (PhyloGraph) v.getOwner()).findAny();

		if (graphOptional.isPresent()) {
			var graph = graphOptional.get();

			for (var id : taxonLabelMap.keySet()) {
				try {
					var label = taxonLabelMap.get(id);
					if (label != null) {
						var node = graph.getTaxon2Node(id);
						// a label is saved by its offset from its node. A drag by hand changes the layout coordinates: it
						// records this label and brings every other label along, so that a reload restores the drawing
						// whole. A change of the translation, which the layout, Straighten and a move of the node bind,
						// records this label alone.
						label.layoutXProperty().addListener((v, o, n) -> recordLabelPosition(node, true));
						label.layoutYProperty().addListener((v, o, n) -> recordLabelPosition(node, true));
						label.translateXProperty().addListener((v, o, n) -> recordLabelPosition(node, false));
						label.translateYProperty().addListener((v, o, n) -> recordLabelPosition(node, false));

						var shape = nodeShapeMap.get(node);
						var taxon = idTaxonMap.apply(id);
						if (taxon != null && shape != null) {
							shape.setOnContextMenuRequested(m -> showContextMenu(m, stage, undoManager, label));

							label.setOnMouseClicked(e -> {
								if (e.isStillSincePress()) {
									if (!e.isShiftDown() && !e.isShortcutDown() && ProgramProperties.isDesktop())
										taxonSelectionModel.clearSelection();
									taxonSelectionModel.toggleSelection(taxon);
									e.consume();
								}
							});

							label.setOnMouseEntered(shape.getOnMouseEntered());
							label.setOnMouseExited(shape.getOnMouseExited());

							var start = new Single<Point2D>();
							var end = new Single<Point2D>();

							label.setOnMousePressed(e -> {
								if (taxonSelectionModel.isSelected(taxon)) {
									mouseDownX = e.getScreenX();
									mouseDownY = e.getScreenY();
									start.set(new Point2D(mouseDownX, mouseDownY));
									end.set(start.get());
									e.consume();
								}
							});

							label.setOnMouseDragged(e -> {
								if (taxonSelectionModel.isSelected(taxon)) {
									for (var wTaxon : taxonSelectionModel.getSelectedItems()) {
										var wLabel = taxonLabelMap.get(taxonIdMap.apply(wTaxon));

										var dx = e.getScreenX() - mouseDownX;
										var dy = e.getScreenY() - mouseDownY;
										wLabel.setLayoutX(wLabel.getLayoutX() + dx);
										wLabel.setLayoutY(wLabel.getLayoutY() + dy);
									}
									mouseDownX = e.getScreenX();
									mouseDownY = e.getScreenY();
									end.set(new Point2D(mouseDownX, mouseDownY));
									e.consume();
								}
							});

							label.setOnMouseReleased(e -> {
								if (!e.isStillSincePress()) {
									undoManager.add("move label",
											() -> {
												label.setLayoutX(label.getLayoutX() - (end.get().getX() - start.get().getX()));
												label.setLayoutY(label.getLayoutY() - (end.get().getY() - start.get().getY()));
											},
											() -> {
												label.setLayoutX(label.getLayoutX() + (end.get().getX() - start.get().getX()));
												label.setLayoutY(label.getLayoutY() + (end.get().getY() - start.get().getY()));
											});
								}
							});
						}
					}
				} catch (Exception ignored) {
				}
			}

			for (var entry : edgeShapeMap.entrySet()) {
				var edge = entry.getKey();
				var shape = entry.getValue();
				shape.setOnMouseClicked(e -> {
					if (e.isStillSincePress()) {
						if (e.isShiftDown() || e.isShortcutDown())
							edgeSelectionModel.toggleSelection(edge);
						else {
							if (ProgramProperties.isDesktop())
								edgeSelectionModel.clearSelection();
							edgeSelectionModel.select(edge);
						}
						if (e.getClickCount() == 2 && edgeSelectionModel.isSelected(edge)) {
							var fromSource = new HashSet<Node>();
							var fromTarget = new HashSet<Node>();
							GraphTraversals.traverseReachable(edge.getSource(), f -> !edgeSelectionModel.isSelected(f), fromSource::add);
							GraphTraversals.traverseReachable(edge.getTarget(), f -> !edgeSelectionModel.isSelected(f), fromTarget::add);

							if (!SetUtils.intersect(fromSource, fromTarget)) {
								if (fromSource.size() < fromTarget.size()) {
									nodeSelectionModel.selectAll(fromSource);
								}
								if (fromSource.size() > fromTarget.size()) {
									nodeSelectionModel.selectAll(fromTarget);
								}
							}
						}
						e.consume();
					}
				});
				if (shape.hasLabel())
					shape.getLabel().setOnMouseClicked(shape.getOnMouseClicked());

			}
		}
	}

	private static void showContextMenu(ContextMenuEvent event, Stage stage, UndoManager undoManager, RichTextLabel label) {
		var editLabelMenuItem = new MenuItem("Edit Label...");
		editLabelMenuItem.setOnAction(e -> {
			if (ProgramProperties.isDesktop()) {
				NodeLabelDialog.apply(undoManager, stage, label);
			} else {
				NodeLabelDialog.apply(undoManager, label, null);
			}
		});
		var menu = new ContextMenu();
		menu.getItems().add(editLabelMenuItem);
		menu.show(label, event.getScreenX(), event.getScreenY());
	}
}

