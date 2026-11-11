package io.github.jinghui70.rainbow.dbaccess.cnd;

/** CUSTOM 条件值，也支持 JSON 反序列化后的同名属性 Map。 */
public class CustomValue {

    private String type;
    private Object value;

    /** 用于反序列化。 */
    public CustomValue() {
    }

    public CustomValue(String type, Object value) {
        this.type = type;
        this.value = value;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public Object getValue() {
        return value;
    }

    public void setValue(Object value) {
        this.value = value;
    }
}
