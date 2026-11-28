package com.khushi.exchange;

public record Trade(long tradeId, String symbol, long buyOrderId, long sellOrderId,
                    String buyParticipant, String sellParticipant, long price, long quantity, long timeMillis) {}
