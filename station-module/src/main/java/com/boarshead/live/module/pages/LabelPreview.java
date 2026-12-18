package com.boarshead.live.module.pages;

import com.boarshead.live.module.print.CustomField;
import com.boarshead.live.module.print.Label;
import com.boarshead.live.module.print.LabelGraphic;
import com.boarshead.live.module.print.LabelImage;
import com.boarshead.live.module.print.LabelItem;
import com.boarshead.live.module.print.LabelSpec;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class LabelPreview {

    public record Box(String kind, String text, String style, boolean bold, String image) {
    }

    public record View(String aspect, List<Box> boxes) {
    }

    private static final Pattern COLOR = Pattern.compile("^#[0-9A-Fa-f]{6}$");

    private LabelPreview() {
    }

    static View of(Label label, Map<String, String> values) {
        double[] inches = LabelSpec.inches(label.size()) == null ? new double[] {4, 3} : LabelSpec.inches(label.size());
        int across = (int) Math.round(inches[label.vertical() ? 1 : 0] * 300);
        List<Box> boxes = new ArrayList<>();
        for (LabelItem item : label.layout()) {
            if (item == null || item.field() == null) {
                continue;
            }
            String kind = LabelSpec.kind(item.field());
            String text = values == null ? placeholder(label, item.field()) : values.getOrDefault(item.field(), "");
            StringBuilder style = new StringBuilder(String.format(Locale.US, "left:%d%%;top:%d%%;", item.x(), item.y()));
            double cqw = LabelSpec.fontDots(LabelSpec.textSize(item.size()) ? item.size() : "M", across, 300) * 100.0 / across;
            style.append(String.format(Locale.US, "font-size:%.1fcqw;", "text".equals(kind) ? cqw : 2.6));
            if (item.w() != null && !"text".equals(kind)) {
                style.append("width:").append(item.w()).append("%;");
            }
            if (item.h() != null && "bar".equals(kind)) {
                style.append("height:").append(item.h()).append("%;");
            }
            if (item.bg() != null && COLOR.matcher(item.bg()).matches()) {
                style.append("background:").append(item.bg()).append(";color:")
                        .append(LabelSpec.dark(item.bg()) ? "#fff" : "#000").append(';');
            }
            switch (item.turn()) {
                case 90 -> style.append("transform-origin:0 0;transform:rotate(90deg) translateY(-100%);");
                case 180 -> style.append("transform-origin:0 0;transform:rotate(180deg) translate(-100%,-100%);");
                case 270 -> style.append("transform-origin:0 0;transform:rotate(270deg) translateX(-100%);");
                default -> { }
            }
            String image = label.images().stream().filter(i -> i.field().equals(item.field())).findFirst()
                    .map(LabelGraphic::bmpDataUri).orElse(null);
            boxes.add(new Box(kind, image == null ? text : "", style.toString(), item.bold(), image));
        }
        return new View(label.vertical() ? inches[1] + " / " + inches[0] : inches[0] + " / " + inches[1], boxes);
    }

    private static String placeholder(Label label, String field) {
        for (CustomField c : label.customFields()) {
            if (c.field().equals(field)) {
                return c.name();
            }
        }
        return field;
    }
}
