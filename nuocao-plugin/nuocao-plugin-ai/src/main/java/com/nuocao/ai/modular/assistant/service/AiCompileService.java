package com.nuocao.ai.modular.assistant.service;

import com.nuocao.ai.modular.assistant.param.AiCompileParam;
import com.nuocao.ai.modular.assistant.result.AiCompileResult;

/**
 * 编译 + 体检。幂等、无副作用：不改状态、不写版本，可反复调用。
 */
public interface AiCompileService {

    AiCompileResult compile(AiCompileParam param);
}
