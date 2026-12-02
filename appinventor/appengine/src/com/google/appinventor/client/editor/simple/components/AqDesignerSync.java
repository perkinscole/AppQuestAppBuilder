// -*- mode: java; c-basic-offset: 2; -*-
// AppQuest additions to App Inventor.
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.client.editor.simple.components;

import com.google.appinventor.client.appquest.AqBridge;
import com.google.appinventor.client.editor.designer.DesignerChangeListener;
import com.google.appinventor.client.editor.youngandroid.YaFormEditor;
import com.google.appinventor.client.properties.json.ClientJsonParser;
import com.google.appinventor.client.widgets.properties.EditableProperty;
import com.google.appinventor.shared.properties.json.JSONObject;
import com.google.appinventor.shared.properties.json.JSONValue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the Designer in step between people working on the same project.
 *
 * <p>Each local change to a screen (a property edit, a component added, moved,
 * renamed or deleted) is turned into a small operation and handed to the
 * collaboration channel. Operations arriving from other people are applied to
 * the local mock components through the same methods the Designer itself uses,
 * so the blocks editor, the component tree and auto-save all react as usual.
 *
 * <p>Components are identified by their Uuid property, which is saved in the
 * project file and is therefore the same in every browser.
 */
public final class AqDesignerSync implements DesignerChangeListener {
  private static final ClientJsonParser JSON = new ClientJsonParser();

  /** True while a change that came from someone else is being applied. */
  private static boolean applyingRemote = false;

  private final YaFormEditor editor;

  public AqDesignerSync(YaFormEditor editor) {
    this.editor = editor;
  }

  // ------------------------------------------------------------ outgoing

  private void send(String kind, MockComponent component, String a, String b, int index) {
    if (applyingRemote || !editor.isLoadComplete()) {
      return;
    }
    AqBridge.sendDesignerOp(Long.toString(editor.getProjectId()), editor.getForm().getName(),
        kind, component.getUuid(), a, b, index);
  }

  @Override
  public void onComponentPropertyChanged(MockComponent component, String propertyName,
      String propertyValue) {
    if (MockComponent.PROPERTY_NAME_UUID.equals(propertyName)
        || !component.isPropertyPersisted(propertyName)) {
      return;
    }
    send("prop", component, propertyName, propertyValue, 0);
  }

  @Override
  public void onComponentRemoved(MockComponent component, boolean permanentlyDeleted) {
    // A non-permanent removal is the first half of a move; the "add" that
    // follows carries the new position.
    if (permanentlyDeleted) {
      send("remove", component, "", "", 0);
    }
  }

  @Override
  public void onComponentAdded(MockComponent component) {
    MockContainer parent = component.getContainer();
    if (parent == null) {
      return;
    }
    send("add", component, parent.getUuid(), editor.aqEncodeComponent(component),
        parent.getChildren().indexOf(component));
  }

  @Override
  public void onComponentRenamed(MockComponent component, String oldName) {
    send("rename", component, component.getName(), "", 0);
  }

  @Override
  public void onComponentSelectionChange(MockComponent component, boolean selected) {
  }

  // ------------------------------------------------------------ incoming

  private static void collect(MockComponent component, Map<String, MockComponent> byUuid) {
    byUuid.put(component.getUuid(), component);
    for (MockComponent child : component.getChildren()) {
      collect(child, byUuid);
    }
  }

  private static Map<String, MockComponent> index(YaFormEditor editor) {
    Map<String, MockComponent> byUuid = new HashMap<>();
    collect(editor.getForm(), byUuid);
    return byUuid;
  }

  private static void setProperty(MockComponent component, String name, String value) {
    if (!component.hasProperty(name) || value.equals(component.getPropertyValue(name))) {
      return;
    }
    component.changeProperty(name, value);
    EditableProperty property = component.getProperties().getProperty(name);
    if (property != null && property.getEditor() != null) {
      property.getEditor().refresh();
    }
  }

  /** Puts a component at the given position in a container, moving it if need be. */
  private static void place(YaFormEditor editor, MockComponent component, MockContainer parent,
      int index) {
    MockContainer old = component.getContainer();
    if (old == parent && parent.getChildren().indexOf(component) == index) {
      return;
    }
    if (component instanceof MockContainer) {
      // never move a container into itself or one of its own children
      for (MockContainer c = parent; c != null; c = c.getContainer()) {
        if (c == component) {
          return;
        }
      }
    }
    if (old != null) {
      old.removeComponent(component, false);
    }
    int size = parent.getChildren().size();
    parent.addComponent(component, index < 0 || index > size ? size : index);
    if (!component.isVisibleComponent()) {
      editor.getNonVisibleComponentsPanel().addComponent(component);
    }
  }

  /**
   * Applies one operation received from another person.
   */
  public static void applyRemote(YaFormEditor editor, String kind, String uuid, String a,
      String b, int index) {
    if (editor == null || !editor.isLoadComplete() || editor.getForm() == null) {
      return;
    }
    applyingRemote = true;
    try {
      Map<String, MockComponent> byUuid = index(editor);
      MockComponent component = byUuid.get(uuid);
      if ("prop".equals(kind)) {
        if (component != null) {
          setProperty(component, a, b);
        }
      } else if ("rename".equals(kind)) {
        if (component != null && !a.equals(component.getName())) {
          component.rename(a);
        }
      } else if ("remove".equals(kind)) {
        if (component != null && !component.isForm()) {
          component.delete();
        }
      } else if ("add".equals(kind)) {
        MockComponent parent = byUuid.get(a);
        if (!(parent instanceof MockContainer)) {
          return;
        }
        if (component == null) {
          component = editor.aqCreateComponent(JSON.parse(b).asObject(), (MockContainer) parent);
        }
        place(editor, component, (MockContainer) parent, index);
      }
    } finally {
      applyingRemote = false;
    }
  }

  private static void collectUuids(JSONObject json, Set<String> uuids) {
    Map<String, JSONValue> properties = json.getProperties();
    if (properties.containsKey(MockComponent.PROPERTY_NAME_UUID)) {
      uuids.add(properties.get(MockComponent.PROPERTY_NAME_UUID).asString().getString());
    }
    if (properties.containsKey("$Components")) {
      for (JSONValue child : properties.get("$Components").asArray().getElements()) {
        collectUuids(child.asObject(), uuids);
      }
    }
  }

  private static void reconcileComponent(YaFormEditor editor, MockComponent component,
      JSONObject json) {
    Map<String, JSONValue> properties = json.getProperties();
    String name = properties.get("$Name").asString().getString();
    if (!component.isForm() && !name.equals(component.getName())) {
      component.rename(name);
    }
    // Properties missing from the saved form are at their default value.
    List<String[]> changes = new ArrayList<>();
    for (EditableProperty property : component.getProperties()) {
      String propertyName = property.getName();
      if (MockComponent.PROPERTY_NAME_UUID.equals(propertyName)
          || MockComponent.PROPERTY_NAME_NAME.equals(propertyName)
          || !component.isPropertyPersisted(propertyName)) {
        continue;
      }
      String wanted = properties.containsKey(propertyName)
          ? properties.get(propertyName).asString().getString() : property.getDefaultValue();
      if (!wanted.equals(property.getValue())) {
        changes.add(new String[] {propertyName, wanted});
      }
    }
    for (String[] change : changes) {
      setProperty(component, change[0], change[1]);
    }
    if (!(component instanceof MockContainer) || !properties.containsKey("$Components")) {
      return;
    }
    MockContainer container = (MockContainer) component;
    int position = 0;
    for (JSONValue childValue : properties.get("$Components").asArray().getElements()) {
      JSONObject childJson = childValue.asObject();
      Map<String, JSONValue> childProperties = childJson.getProperties();
      String uuid = childProperties.containsKey(MockComponent.PROPERTY_NAME_UUID)
          ? childProperties.get(MockComponent.PROPERTY_NAME_UUID).asString().getString() : null;
      MockComponent child = uuid == null ? null : index(editor).get(uuid);
      if (child == null) {
        child = editor.aqCreateComponent(childJson, container);
        place(editor, child, container, position);
      } else {
        place(editor, child, container, position);
        reconcileComponent(editor, child, childJson);
      }
      position++;
    }
  }

  /**
   * Makes the local copy of a screen match a complete description of it (the
   * same JSON that is saved in the .scm file), changing only what differs.
   * Used when joining a project other people already have open.
   */
  public static void reconcile(YaFormEditor editor, String formJson) {
    if (editor == null || !editor.isLoadComplete() || editor.getForm() == null) {
      return;
    }
    JSONObject form = JSON.parse(formJson).asObject().getProperties().get("Properties").asObject();
    applyingRemote = true;
    try {
      Set<String> wanted = new HashSet<>();
      collectUuids(form, wanted);
      for (MockComponent component : new ArrayList<>(index(editor).values())) {
        // an earlier delete of a container may already have removed this one
        if (!component.isForm() && !wanted.contains(component.getUuid())
            && component.getContainer() != null
            && index(editor).containsKey(component.getUuid())) {
          component.delete();
        }
      }
      reconcileComponent(editor, editor.getForm(), form);
    } finally {
      applyingRemote = false;
    }
  }
}
