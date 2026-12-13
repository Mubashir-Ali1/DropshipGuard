package org.example.common;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class CommonView {
    private Integer code;
    private String message;
    private Object data;

    public CommonView(Integer code, String message) {
        this.code = code;
        this.message = message;
    }
}