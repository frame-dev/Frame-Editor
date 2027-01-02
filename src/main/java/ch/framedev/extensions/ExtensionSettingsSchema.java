package ch.framedev.extensions;

import java.util.*;

/**
 * Declarative private, typed settings storage. Version 0 is a legacy unversioned store.
 * @param version current positive schema version
 * @param fields declared typed settings fields
 * @param migrations ordered declarative forward migration steps
 */
public record ExtensionSettingsSchema(int version, List<ExtensionSetting<?>> fields,
                                      List<Migration> migrations) {
    /**
     * A single forward step: rename existing fields, explicitly discard obsolete fields.
     * No arbitrary code, cross-owner access or conversion of secret/approval fields.
     * @param fromVersion source schema version for one forward migration step
     * @param renames mapping from old schema keys to new keys
     * @param removals obsolete schema keys explicitly removed
     */
    public record Migration(int fromVersion, Map<String,String> renames, Set<String> removals) {
        /**
         * Creates a Migration with the documented component values.
         * @param fromVersion source schema version for one forward migration step
         * @param renames mapping from old schema keys to new keys
         * @param removals obsolete schema keys explicitly removed
         */
        public Migration {
            if (fromVersion < 0) throw new IllegalArgumentException("Invalid source schema version");
            renames = Map.copyOf(renames);
            removals = Set.copyOf(removals);
            if (renames.size()+removals.size()>64 || new HashSet<>(renames.values()).size()!=renames.size())
                throw new IllegalArgumentException("Invalid migration");
            for (var entry : renames.entrySet()) {
                checkId(entry.getKey()); checkId(entry.getValue());
                if(entry.getKey().equals(entry.getValue()) || renames.containsKey(entry.getValue())
                        || removals.contains(entry.getKey()) || removals.contains(entry.getValue()))
                    throw new IllegalArgumentException("Overlapping migration fields");
            }
            removals.forEach(Migration::checkId);
        }
        private static void checkId(String id) {
            if(id==null || !id.matches("[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,79}") || id.contains(".."))
                throw new IllegalArgumentException("Invalid migration field ID");
        }
    }
    /**
     * Creates an ExtensionSettingsSchema with the documented component values.
     * @param version current positive schema version
     * @param fields declared typed settings fields
     * @param migrations ordered declarative forward migration steps
     */
    public ExtensionSettingsSchema {
        if(version<1 || version>10000) throw new IllegalArgumentException("Invalid schema version");
        fields=List.copyOf(fields); migrations=List.copyOf(migrations);
        if(fields.isEmpty() || fields.size()>64 || fields.stream().map(ExtensionSetting::id).distinct().count()!=fields.size()
                || migrations.size()>64 || migrations.stream().anyMatch(m->m.fromVersion()>=version)
                || migrations.stream().map(Migration::fromVersion).distinct().count()!=migrations.size())
            throw new IllegalArgumentException("Invalid settings schema");
    }
}