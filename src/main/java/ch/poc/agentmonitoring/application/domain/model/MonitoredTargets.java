package ch.poc.agentmonitoring.application.domain.model;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The set of targets watched by the agent, with unique names.
 *
 * @param all every configured target, in configuration order
 */
public record MonitoredTargets(List<MonitoredTarget> all) {

    public MonitoredTargets {
        all = List.copyOf(all);
        Set<String> names = new HashSet<>();
        for (MonitoredTarget target : all) {
            if (!names.add(target.name())) {
                throw new IllegalArgumentException("Duplicate target name: " + target.name());
            }
        }
    }

    /**
     * @param name the target name, may be {@code null}
     * @return the target with this exact name, if any
     */
    public Optional<MonitoredTarget> byName(String name) {
        if (name == null) {
            return Optional.empty();
        }
        return all.stream().filter(target -> target.name().equals(name)).findFirst();
    }
}
