/*
 *  Copyright (C) <2024> <XiaoMoMi>
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package net.momirealms.customnameplates.backend.feature.actionbar;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.TranslationArgument;
import net.kyori.adventure.text.renderer.TranslatableComponentRenderer;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renders vanilla translatable components into text the way the client does.
 * The context looks up the template of a translation key, or returns null if it is unknown.
 */
public final class VanillaTranslationRenderer extends TranslatableComponentRenderer<Function<String, String>> {

    public static final VanillaTranslationRenderer INSTANCE = new VanillaTranslationRenderer();

    // The same patterns as vanilla TranslatableContents and Language
    private static final Pattern FORMAT_PATTERN = Pattern.compile("%(?:(\\d+)\\$)?([A-Za-z%]|$)");
    private static final Pattern UNSUPPORTED_FORMAT_PATTERN = Pattern.compile("%(\\d+\\$)?[\\d.]*[df]");

    private VanillaTranslationRenderer() {
    }

    /**
     * Parses a vanilla language file into translation keys and templates.
     *
     * @param json the content of the language file
     * @return the templates by translation key
     */
    public static Map<String, String> parseLanguage(String json) {
        JsonObject object = JsonParser.parseString(json).getAsJsonObject();
        Map<String, String> templates = new HashMap<>(object.size());
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            if (entry.getValue().isJsonPrimitive()) {
                // Vanilla reads %d and %f as %s
                templates.put(entry.getKey(), UNSUPPORTED_FORMAT_PATTERN.matcher(entry.getValue().getAsString()).replaceAll("%$1s"));
            }
        }
        return templates;
    }

    @Override
    protected Component renderTranslatableInner(TranslatableComponent component, Function<String, String> lookup) {
        String template = lookup.apply(component.key());
        List<Component> parts = template == null ? null : decompose(template, component.arguments());
        // Unknown keys may come from a resource pack, and broken templates are shown raw by the client, so both are left to it
        if (parts == null) return this.optionallyRenderChildrenAndStyle(component, lookup);
        TextComponent.Builder builder = Component.text();
        this.mergeStyle(component, builder, lookup);
        builder.append(parts);
        return this.optionallyRenderChildrenAppendAndBuild(component.children(), builder, lookup);
    }

    /**
     * Splits a template into its text and arguments, like vanilla TranslatableContents#decomposeTemplate.
     *
     * @param template the template
     * @param arguments the arguments, already rendered
     * @return the parts, or null where vanilla would fail to format the template
     */
    static @Nullable List<Component> decompose(String template, List<TranslationArgument> arguments) {
        List<Component> parts = new ArrayList<>();
        Matcher matcher = FORMAT_PATTERN.matcher(template);
        int implicitIndex = 0;
        int position = 0;
        while (matcher.find(position)) {
            int start = matcher.start();
            int end = matcher.end();
            if (start > position) {
                String literal = template.substring(position, start);
                if (literal.indexOf('%') != -1) return null;
                parts.add(Component.text(literal));
            }
            String type = matcher.group(2);
            if ("%".equals(type) && end - start == 2) {
                parts.add(Component.text("%"));
            } else if ("s".equals(type)) {
                String explicitIndex = matcher.group(1);
                int index;
                try {
                    index = explicitIndex != null ? Integer.parseInt(explicitIndex) - 1 : implicitIndex++;
                } catch (NumberFormatException e) {
                    return null;
                }
                if (index < 0 || index >= arguments.size()) return null;
                parts.add(arguments.get(index).asComponent());
            } else {
                return null;
            }
            position = end;
        }
        if (position < template.length()) {
            String literal = template.substring(position);
            if (literal.indexOf('%') != -1) return null;
            parts.add(Component.text(literal));
        }
        return parts;
    }
}
