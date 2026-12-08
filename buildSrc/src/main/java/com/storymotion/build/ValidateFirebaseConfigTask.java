package com.storymotion.build;

import groovy.json.JsonSlurper;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

public abstract class ValidateFirebaseConfigTask extends DefaultTask {
  @InputFiles
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract ConfigurableFileCollection getGoogleServicesFiles();

  @InputFiles
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract ConfigurableFileCollection getForbiddenVariantFiles();

  @Internal
  public abstract DirectoryProperty getAppProjectDir();

  @Input
  public abstract Property<String> getExpectedProjectId();

  @Input
  public abstract Property<String> getExpectedPackageName();

  @Input
  public abstract Property<Boolean> getAllowMissingForUnitTestsOnly();

  @TaskAction
  public void validate() {
    List<String> forbiddenPaths = new ArrayList<>();
    Path projectDir = getAppProjectDir().get().getAsFile().toPath().toAbsolutePath().normalize();
    for (File variantFile : getForbiddenVariantFiles().getFiles()) {
      if (variantFile.exists()) {
        Path normalized = variantFile.toPath().toAbsolutePath().normalize();
        String displayPath = normalized.startsWith(projectDir)
            ? projectDir.relativize(normalized).toString().replace('\\', '/')
            : variantFile.getName();
        forbiddenPaths.add("app/" + displayPath);
      }
    }
    if (!forbiddenPaths.isEmpty()) {
      Collections.sort(forbiddenPaths);
      throw new GradleException(
          "Variant-specific Firebase overrides are prohibited; use canonical app/google-services.json only. Found: "
              + String.join(", ", forbiddenPaths));
    }

    if (Boolean.TRUE.equals(getAllowMissingForUnitTestsOnly().get())) {
      return;
    }

    String expectedProjectId = getExpectedProjectId().get();
    String expectedPackage = getExpectedPackageName().get();

    Set<File> files = getGoogleServicesFiles().getFiles();
    File configFile = null;
    for (File candidate : files) {
      if (candidate.exists()) {
        configFile = candidate;
        break;
      }
    }

    if (configFile == null) {
      throw new GradleException(
          "Missing app/google-services.json. Runnable StoryMotion APKs require valid Firebase configuration for project '"
              + expectedProjectId
              + "' and package '"
              + expectedPackage
              + "'. Provision app/google-services.json locally or via the protected CI Environment ci-firebase-config.");
    }

    Object rawParsed;
    try {
      rawParsed = new JsonSlurper().parse(configFile);
    } catch (Exception e) {
      throw new GradleException("Invalid app/google-services.json: content is not valid JSON.");
    }

    if (!(rawParsed instanceof Map<?, ?> parsed)) {
      throw new GradleException("Invalid app/google-services.json: content must be a JSON object.");
    }

    Object projectInfoObj = parsed.get("project_info");
    Map<?, ?> projectInfo = projectInfoObj instanceof Map<?, ?> ? (Map<?, ?>) projectInfoObj : null;
    String actualProjectId =
        projectInfo != null && projectInfo.get("project_id") instanceof String
            ? ((String) projectInfo.get("project_id")).trim()
            : "";
    if (!expectedProjectId.equals(actualProjectId)) {
      throw new GradleException(
          "Firebase configuration project mismatch: expected '"
              + expectedProjectId
              + "', found '"
              + (actualProjectId.isEmpty() ? "<missing>" : actualProjectId)
              + "'.");
    }

    List<?> clients =
        parsed.get("client") instanceof List<?> ? (List<?>) parsed.get("client") : Collections.emptyList();
    List<Map<?, ?>> matchingClients = new ArrayList<>();
    for (Object entry : clients) {
      if (!(entry instanceof Map<?, ?> clientMap)) continue;
      Object clientInfoObj = clientMap.get("client_info");
      if (!(clientInfoObj instanceof Map<?, ?> clientInfo)) continue;
      Object androidInfoObj = clientInfo.get("android_client_info");
      if (!(androidInfoObj instanceof Map<?, ?> androidInfo)) continue;
      Object pkgObj = androidInfo.get("package_name");
      if (pkgObj instanceof String pkg && expectedPackage.equals(pkg.trim())) {
        matchingClients.add(clientMap);
      }
    }

    if (matchingClients.isEmpty()) {
      throw new GradleException(
          "Firebase configuration package mismatch: missing Android client entry for '"
              + expectedPackage
              + "'.");
    }
    if (matchingClients.size() > 1) {
      throw new GradleException(
          "Invalid Firebase configuration: duplicate Android client entries ("
              + matchingClients.size()
              + ") found for '"
              + expectedPackage
              + "'.");
    }

    Map<?, ?> matchingClient = matchingClients.get(0);
    Map<?, ?> clientInfo = (Map<?, ?>) matchingClient.get("client_info");
    String appId =
        clientInfo != null && clientInfo.get("mobilesdk_app_id") instanceof String
            ? ((String) clientInfo.get("mobilesdk_app_id")).trim()
            : "";
    if (appId.isEmpty()) {
      throw new GradleException(
          "Invalid Firebase configuration for '"
              + expectedPackage
              + "': missing client_info.mobilesdk_app_id.");
    }

    List<?> apiKeys =
        matchingClient.get("api_key") instanceof List<?>
            ? (List<?>) matchingClient.get("api_key")
            : Collections.emptyList();
    boolean hasApiKey = false;
    for (Object entry : apiKeys) {
      if (entry instanceof Map<?, ?> keyMap && keyMap.get("current_key") instanceof String key) {
        if (!key.trim().isEmpty()) {
          hasApiKey = true;
          break;
        }
      }
    }
    if (!hasApiKey) {
      throw new GradleException(
          "Invalid Firebase configuration for '" + expectedPackage + "': missing non-empty api_key.");
    }

    List<?> directOauth =
        matchingClient.get("oauth_client") instanceof List<?>
            ? (List<?>) matchingClient.get("oauth_client")
            : Collections.emptyList();
    List<?> otherOauth = Collections.emptyList();
    if (matchingClient.get("services") instanceof Map<?, ?> services
        && services.get("appinvite_service") instanceof Map<?, ?> appInvite
        && appInvite.get("other_platform_oauth_client") instanceof List<?> extra) {
      otherOauth = extra;
    }

    boolean hasWebOauth = hasWebClient(directOauth) || hasWebClient(otherOauth);
    if (!hasWebOauth) {
      throw new GradleException(
          "Invalid Firebase configuration for '"
              + expectedPackage
              + "': missing Web OAuth client (client_type 3).");
    }
  }

  private static boolean hasWebClient(List<?> entries) {
    for (Object entry : entries) {
      if (!(entry instanceof Map<?, ?> map)) continue;
      Object typeObj = map.get("client_type");
      Object idObj = map.get("client_id");
      if (typeObj instanceof Number num
          && num.intValue() == 3
          && idObj instanceof String id
          && !id.trim().isEmpty()) {
        return true;
      }
    }
    return false;
  }
}
