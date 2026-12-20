/*
 *  IView.java Copyright (C) 2024 Daniel H. Huson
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

package splitstree6.view.utils;

import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.scene.Node;
import jloda.fx.undo.UndoManager;
import splitstree6.options.IOptionsCarrier;
import splitstree6.tabs.IDisplayTabPresenter;
import splitstree6.tabs.viewtab.ViewTab;

public interface IView extends IOptionsCarrier {
	String getName();

	Node getRoot();

	void setupMenuItems();

	void setViewTab(ViewTab viewTab);

	int size();

	UndoManager getUndoManager();

	/**
	 * the undo manager of a view is emptied each time the workflow has computed the data of the view anew, as what
	 * has been recorded for undo usually refers to a drawing that no longer exists. A view whose recorded changes
	 * remain valid then returns true here, and empties its undo manager itself when they no longer are
	 *
	 * @return true, if the undo manager is to be kept when the data of the view has been computed anew
	 */
	default boolean isKeepUndoOnUpdate() {
		return false;
	}

	ReadOnlyBooleanProperty emptyProperty();

	Node getMainNode();

	void clear();

	IDisplayTabPresenter getPresenter();

	String getCitation();
}
