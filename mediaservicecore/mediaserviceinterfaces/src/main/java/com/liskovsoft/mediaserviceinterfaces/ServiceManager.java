package com.liskovsoft.mediaserviceinterfaces;

public interface ServiceManager {
    SignInService getSignInService();
    RemoteControlService getRemoteControlService();
    ContentService getContentService();
    MediaItemService getMediaItemService();
    LiveChatService getLiveChatService();
    CommentsService getCommentsService();
    NotificationsService getNotificationsService();
    ChannelGroupService getChannelGroupService();
    void invalidateCache();
    void refreshCacheIfNeeded();
    void switchNextClient();
    void switchNextClientNow();
    /** Back to the engine's default playback client, which has HLS for live streams. */
    void resetPlaybackClient();
    /** Forgets the stream links kept for the last video, so its next lookup asks YouTube again. */
    void invalidatePlaybackCache();
    void switchNextSubsFormat();
    void reloadPlayerResponse(String videoId, String reloadPlaybackToken);
}
