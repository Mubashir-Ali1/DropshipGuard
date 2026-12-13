package org.example.entity;

import org.springframework.data.mongodb.core.mapping.Field;

/**
 * A single decoded property of a SKU, e.g. Color=Pink, Size=Queen, Ships From=US.
 * Embedded inside Sku.
 */
public class SkuProperty {

    /** e.g. "Color", "Size", "Ships From". */
    private String name;

    /** e.g. "Pink", "Queen", "United States". */
    private String value;

    /** AliExpress's own definition label, e.g. "12pcs", "50X60INCH". */
    private String definition;

    public SkuProperty() {
    }

    public SkuProperty(String name, String value, String definition) {
        this.name = name;
        this.value = value;
        this.definition = definition;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getValue() {
        return value;
    }

    public void setValue(String value) {
        this.value = value;
    }

    public String getDefinition() {
        return definition;
    }

    public void setDefinition(String definition) {
        this.definition = definition;
    }
}
