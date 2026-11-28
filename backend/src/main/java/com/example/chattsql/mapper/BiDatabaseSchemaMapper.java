package com.example.chattsql.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.chattsql.entity.BiDatabaseSchema;
import org.apache.ibatis.annotations.Mapper;

/**
 * 表结构元数据 Mapper。
 */
@Mapper
public interface BiDatabaseSchemaMapper extends BaseMapper<BiDatabaseSchema> {
}
