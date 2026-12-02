// -*- mode: java; c-basic-offset: 2; -*-
// AppQuest additions to App Inventor.
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0

package com.google.appinventor.client.appquest;

import com.google.appinventor.client.Ode;
import com.google.appinventor.client.OdeAsyncCallback;
import com.google.appinventor.client.editor.FileEditor;
import com.google.appinventor.client.editor.ProjectEditor;
import com.google.appinventor.client.editor.designer.DesignerEditor;
import com.google.appinventor.client.editor.simple.components.AqDesignerSync;
import com.google.appinventor.client.editor.youngandroid.YaFormEditor;
import com.google.appinventor.client.explorer.project.Project;
import com.google.appinventor.client.explorer.project.ProjectChangeAdapter;
import com.google.appinventor.shared.rpc.project.ProjectNode;
import com.google.appinventor.shared.rpc.project.ProjectRootNode;
import com.google.gwt.core.client.JsArrayString;
import com.google.gwt.user.client.Command;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Connects the GWT editor to the AppQuest script (static/appquest/appquest.js),
 * which draws the collaboration bar and talks to the live collaboration
 * channel. The script calls in through {@code window.AQBridge}; this class
 * calls out through {@code window.AQCollab}.
 */
public final class AqBridge {
  private static final Set<Long> watchedProjects = new HashSet<>();
  private static boolean applyingRemoteTree = false;

  private AqBridge() {
  }

  /** Called once the editor UI exists. */
  public static void init() {
    export(Ode.getInstance().isReadOnly());
  }

  /** Called whenever a project is opened in the editor. */
  public static void projectOpened(final Project project) {
    if (watchedProjects.add(project.getProjectId())) {
      project.addProjectChangeListener(new ProjectChangeAdapter() {
        @Override
        public void onProjectNodeAdded(Project p, ProjectNode node) {
          treeChanged(p);
        }

        @Override
        public void onProjectNodeRemoved(Project p, ProjectNode node) {
          treeChanged(p);
        }
      });
    }
    notifyOpened(Long.toString(project.getProjectId()), project.getProjectName());
  }

  private static void treeChanged(Project project) {
    if (!applyingRemoteTree) {
      notifyTree(Long.toString(project.getProjectId()));
    }
  }

  private static YaFormEditor formEditor(String projectId, String formName) {
    ProjectEditor projectEditor =
        Ode.getInstance().getEditorManager().getOpenProjectEditor(Long.parseLong(projectId));
    if (projectEditor == null) {
      return null;
    }
    FileEditor editor = projectEditor.getFileEditor(formName, DesignerEditor.EDITOR_TYPE);
    return editor instanceof YaFormEditor ? (YaFormEditor) editor : null;
  }

  // ---- called from JavaScript ----

  private static String currentProjectId() {
    return Long.toString(Ode.getInstance().getCurrentYoungAndroidProjectId());
  }

  private static String currentProjectName() {
    Project project = Ode.getInstance().getProjectManager()
        .getProject(Ode.getInstance().getCurrentYoungAndroidProjectId());
    return project == null ? "" : project.getProjectName();
  }

  private static void applyDesignerOp(String projectId, String formName, String kind,
      String uuid, String a, String b, int index) {
    AqDesignerSync.applyRemote(formEditor(projectId, formName), kind, uuid, a, b, index);
  }

  private static String formJson(String projectId, String formName) {
    YaFormEditor editor = formEditor(projectId, formName);
    return editor == null || !editor.isLoadComplete() ? null : editor.aqEncodeForm();
  }

  private static void reconcileForm(String projectId, String formName, String json) {
    AqDesignerSync.reconcile(formEditor(projectId, formName), json);
  }

  private static JsArrayString formNames(String projectId) {
    JsArrayString names = JsArrayString.createArray().cast();
    ProjectEditor projectEditor =
        Ode.getInstance().getEditorManager().getOpenProjectEditor(Long.parseLong(projectId));
    if (projectEditor != null) {
      for (FileEditor editor : projectEditor.getOpenFileEditors()) {
        if (editor instanceof YaFormEditor && ((YaFormEditor) editor).isLoadComplete()) {
          names.push(((YaFormEditor) editor).getForm().getName());
        }
      }
    }
    return names;
  }

  private static void saveNow() {
    Ode.getInstance().getEditorManager().saveDirtyEditors(new Command() {
      @Override
      public void execute() {
      }
    });
  }

  private static void syncNodes(Project project, ProjectNode mine, ProjectNode theirs) {
    for (ProjectNode child : new ArrayList<>(mine.getChildren())) {
      if (theirs.findNode(child.getFileId()) == null) {
        project.deleteNode(child);
      }
    }
    List<ProjectNode> incoming = new ArrayList<>();
    for (ProjectNode child : theirs.getChildren()) {
      incoming.add(child);
    }
    for (ProjectNode child : incoming) {
      ProjectNode existing = null;
      for (ProjectNode candidate : mine.getChildren()) {
        if (candidate.getFileId().equals(child.getFileId())) {
          existing = candidate;
          break;
        }
      }
      if (existing == null) {
        project.addNode(mine, child);
      } else {
        syncNodes(project, existing, child);
      }
    }
  }

  /** Fetches the project's file list again after someone else added or removed files. */
  private static void refreshNodes(String projectId) {
    final Project project =
        Ode.getInstance().getProjectManager().getProject(Long.parseLong(projectId));
    if (project == null || project.getRootNode() == null) {
      return;
    }
    Ode.getInstance().getProjectService().getProject(project.getProjectId(),
        new OdeAsyncCallback<ProjectRootNode>() {
          @Override
          public void onSuccess(ProjectRootNode fresh) {
            applyingRemoteTree = true;
            try {
              syncNodes(project, project.getRootNode(), fresh);
            } finally {
              applyingRemoteTree = false;
            }
          }
        });
  }

  // ---- calls into JavaScript ----

  public static native void sendDesignerOp(String projectId, String formName, String kind,
      String uuid, String a, String b, int index) /*-{
    if ($wnd.AQCollab) {
      $wnd.AQCollab.designerChanged(projectId, formName, kind, uuid, a, b, index);
    }
  }-*/;

  private static native void notifyOpened(String projectId, String name) /*-{
    if ($wnd.AQCollab) {
      $wnd.AQCollab.projectOpened(projectId, name);
    }
  }-*/;

  private static native void notifyTree(String projectId) /*-{
    if ($wnd.AQCollab) {
      $wnd.AQCollab.treeChanged(projectId);
    }
  }-*/;

  /** Tells the script about a new Blockly workspace so it can follow its changes. */
  public static native void workspaceCreated(Object workspace) /*-{
    $wnd.AQWorkspaces = $wnd.AQWorkspaces || [];
    $wnd.AQWorkspaces.push(workspace);
    if ($wnd.AQCollab) {
      $wnd.AQCollab.workspaceCreated(workspace);
    }
  }-*/;

  private static native void export(boolean readOnly) /*-{
    $wnd.AQBridge = {
      readOnly: readOnly,
      currentProjectId: $entry(@com.google.appinventor.client.appquest.AqBridge::currentProjectId()),
      currentProjectName: $entry(@com.google.appinventor.client.appquest.AqBridge::currentProjectName()),
      applyDesignerOp: $entry(@com.google.appinventor.client.appquest.AqBridge::applyDesignerOp(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)),
      formJson: $entry(@com.google.appinventor.client.appquest.AqBridge::formJson(Ljava/lang/String;Ljava/lang/String;)),
      reconcileForm: $entry(@com.google.appinventor.client.appquest.AqBridge::reconcileForm(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)),
      formNames: $entry(@com.google.appinventor.client.appquest.AqBridge::formNames(Ljava/lang/String;)),
      saveNow: $entry(@com.google.appinventor.client.appquest.AqBridge::saveNow()),
      refreshNodes: $entry(@com.google.appinventor.client.appquest.AqBridge::refreshNodes(Ljava/lang/String;))
    };
    if ($wnd.AQCollab) {
      $wnd.AQCollab.bridgeReady();
    }
  }-*/;
}
