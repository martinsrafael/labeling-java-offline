package com.boarshead.live.module;

import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class Views {

    private final TemplateEngine engine = new TemplateEngine();
    private final String moduleVersion;
    private final Features features;

    Views(String moduleVersion, Features features) {
        this.moduleVersion = moduleVersion;
        this.features = features;
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver(Views.class.getClassLoader());
        resolver.setPrefix("module/templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resolver.setCacheable(true);
        engine.setTemplateResolver(resolver);
    }

    public String page(String template, Map<String, Object> model) {
        return engine.process(template, context(model));
    }

    public String fragment(String template, String selector, Map<String, Object> model) {
        return engine.process(template, Set.of(selector), context(model));
    }

    private Context context(Map<String, Object> model) {
        Map<String, Object> all = new HashMap<>(model);
        all.put("moduleVersion", moduleVersion);
        all.put("historyMenu", features.history());
        return new Context(Locale.US, all);
    }
}
