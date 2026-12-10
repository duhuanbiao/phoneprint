package com.phoneprint.app.core.pptx;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 极简 DOM：把 DrawingML 读成一棵可随机访问的节点树。
 *
 * <p>为什么不用流式解析：OOXML 的继承（slide → layout → master）与
 * 「属性散落在不同层级」的特点，用流式状态机写出来极其难维护——
 * 需要反复前进/回退、手工维护深度、还容易把自闭合标签读错。
 * PPT 的单页 XML 只有几十 KB，读成树再按需查询简单得多，
 * 内存与耗时都可以忽略（一页 slide 的 DOM 约几百个节点）。
 *
 * <p>节点只保留：本地名、属性表、文本、子节点。DrawingML 的语义完全由调用方解释。
 */
final class XNode {

    final String name;
    final List<String> attrNames = new ArrayList<>();
    final List<String> attrValues = new ArrayList<>();
    final List<XNode> children = new ArrayList<>();
    StringBuilder text;

    private XNode(String name) {
        this.name = name;
    }

    /* ---------------- 构建 ---------------- */

    static XNode parse(byte[] data) {
        if (data == null) return null;
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            p.setInput(new ByteArrayInputStream(data), "UTF-8");
            XNode root = null;
            List<XNode> stack = new ArrayList<>();
            int event = p.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    XNode node = new XNode(local(p.getName()));
                    for (int i = 0; i < p.getAttributeCount(); i++) {
                        String an = p.getAttributeName(i);
                        // 属性同时保留「原名（含前缀）」与「本地名」：
                        // DrawingML 里 r:id 与 id 是两个不同属性（前者是关系 id，
                        // 后者是编号），去掉前缀会撞车。
                        node.attrNames.add(an == null ? "" : an);
                        node.attrValues.add(p.getAttributeValue(i));
                    }
                    if (stack.isEmpty()) {
                        root = node;
                    } else {
                        stack.get(stack.size() - 1).children.add(node);
                    }
                    stack.add(node);
                } else if (event == XmlPullParser.TEXT) {
                    if (!stack.isEmpty()) {
                        String t = p.getText();
                        if (t != null && !t.isEmpty()) {
                            XNode top = stack.get(stack.size() - 1);
                            if (top.text == null) top.text = new StringBuilder();
                            top.text.append(t);
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    if (!stack.isEmpty()) stack.remove(stack.size() - 1);
                }
                event = p.next();
            }
            return root;
        } catch (Exception e) {
            return null;
        }
    }

    private static String local(String name) {
        if (name == null) return "";
        int i = name.indexOf(':');
        return i < 0 ? name : name.substring(i + 1);
    }

    /* ---------------- 查询 ---------------- */

    /**
     * 取属性值。
     *
     * <p>属性名带前缀时（如 "r:id"）只做精确匹配，不去前缀——DrawingML 里
     * {@code r:id} 和 {@code id} 语义完全不同（前者是关系 id，后者是编号），
     * 模糊匹配会把两者混为一谈。裸名（如 "val"）则允许匹配任意前缀的同名属性，
     * 因为不同生成器给 DrawingML 用的前缀不统一。
     */
    String attr(String name) {
        for (int i = 0; i < attrNames.size(); i++) {
            if (name.equals(attrNames.get(i))) return attrValues.get(i);
        }
        if (name.indexOf(':') >= 0) return null;
        for (int i = 0; i < attrNames.size(); i++) {
            String n = attrNames.get(i);
            if (n.endsWith(":" + name)) return attrValues.get(i);
        }
        return null;
    }

    float floatAttr(String name, float def) {
        String v = attr(name);
        if (v == null || v.isEmpty()) return def;
        try {
            return Float.parseFloat(v.trim());
        } catch (Exception e) {
            return def;
        }
    }

    int intAttr(String name, int def) {
        String v = attr(name);
        if (v == null || v.isEmpty()) return def;
        try {
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return def;
        }
    }

    boolean boolAttr(String name, boolean def) {
        String v = attr(name);
        if (v == null) return def;
        return "1".equals(v) || "true".equalsIgnoreCase(v);
    }

    String text() {
        return text == null ? "" : text.toString();
    }

    /** 第一个同名子节点。 */
    XNode child(String name) {
        for (XNode c : children) if (name.equals(c.name)) return c;
        return null;
    }

    /** 所有同名子节点。 */
    List<XNode> children(String name) {
        List<XNode> out = new ArrayList<>();
        for (XNode c : children) if (name.equals(c.name)) out.add(c);
        return out;
    }

    /** 深度优先找第一个同名后代（不限层级）。 */
    XNode find(String name) {
        for (XNode c : children) {
            if (name.equals(c.name)) return c;
            XNode deep = c.find(name);
            if (deep != null) return deep;
        }
        return null;
    }

    /** 直接子节点里取第一个匹配的（多个名字任一）。 */
    XNode childOf(String... names) {
        for (XNode c : children) {
            for (String n : names) if (n.equals(c.name)) return c;
        }
        return null;
    }

    /** 是否是形状树里的图形节点（sp / pic / graphicFrame / grpSp / cxnSp 连线）。 */
    boolean isShapeNode() {
        return "sp".equals(name) || "pic".equals(name) || "cxnSp".equals(name)
                || "graphicFrame".equals(name) || "grpSp".equals(name);
    }

    @Override
    public String toString() {
        return "<" + name + " " + attrNames.size() + " attrs, "
                + children.size() + " children>";
    }
}
