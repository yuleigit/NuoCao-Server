package com.nuocao.websocket.core.message;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.Setter;

/**
 * WebSocket 下行结果体。
 * <p>
 * 报文示例：{@code {"code":0,"msg":"","type":"order.paid","action":"notice","reqId":"c1f2","content":{}}}
 */
@Getter
@Setter
public class WsResult<T> extends WsMessage {

    /** 状态码，0 表示成功 */
    private int code;

    /** 提示信息 */
    private String msg;

    public WsResult() {
    }

    public static <T> WsResult<T> success(String type, String action, String reqId, T content) {
        WsResult<T> result = new WsResult<>();
        result.setCode(WsConst.CODE_SUCCESS);
        result.setMsg("");
        result.setType(type);
        result.setAction(action);
        result.setReqId(reqId);
        result.setContent(content);
        return result;
    }

    public static <T> WsResult<T> error(int code, String msg, String type, String action, String reqId) {
        WsResult<T> result = new WsResult<>();
        result.setCode(code);
        result.setMsg(msg);
        result.setType(type);
        result.setAction(action);
        result.setReqId(reqId);
        return result;
    }

    /**
     * 是否为成功结果，仅用于服务端判断，不参与序列化
     */
    @JsonIgnore
    public boolean isSuccess() {
        return code == WsConst.CODE_SUCCESS;
    }
}
