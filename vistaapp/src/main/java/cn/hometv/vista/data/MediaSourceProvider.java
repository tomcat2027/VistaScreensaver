package cn.hometv.vista.data;

import java.util.List;

/** Abstraction for loading Vista clips from bundled assets or future external sources. */
public interface MediaSourceProvider {
    List<VistaClip> loadClips();
}
