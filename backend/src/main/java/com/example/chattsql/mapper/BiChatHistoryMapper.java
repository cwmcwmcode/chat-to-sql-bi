package com.example.chattsql.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.chattsql.entity.BiChatHistory;
import org.apache.ibatis.annotations.Mapper;

/**
 * BI 对话历史 Mapper。
 */
@Mapper
public interface BiChatHistoryMapper extends BaseMapper<BiChatHistory> {
}
