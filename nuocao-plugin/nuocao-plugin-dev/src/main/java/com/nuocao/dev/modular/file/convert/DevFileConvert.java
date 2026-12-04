package com.nuocao.dev.modular.file.convert;

import com.nuocao.common.page.PageResult;
import com.nuocao.dev.modular.config.entity.DevConfig;
import com.nuocao.dev.modular.config.param.DevConfigAddParam;
import com.nuocao.dev.modular.config.param.DevConfigEditParam;
import com.nuocao.dev.modular.config.result.DevConfigKeyValueResult;
import com.nuocao.dev.modular.file.entity.DevFile;
import com.nuocao.dev.modular.file.result.DevFileResult;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;

import java.util.List;

/**
 * 文件配置 转换器
 */
@Mapper
public interface DevFileConvert {

    DevFileConvert INSTANCE = Mappers.getMapper(DevFileConvert.class);


    PageResult<DevFileResult> convertPage(PageResult<DevFile> page);

    List<DevFileResult> convertList(List<DevFile> list);

    DevFileResult convert(DevFile bean);


}
