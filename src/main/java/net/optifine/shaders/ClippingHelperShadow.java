package net.optifine.shaders;

import net.minecraft.client.renderer.culling.ClippingHelper;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.vector.Matrix4f;
import net.minecraft.util.math.vector.Vector4f;

/**
 * Shadow-pass culler. Combines:
 *  - the exact shadow map frustum (only casters inside what the shadow camera renders), and
 *  - an Iris-style extruded view frustum (casters whose shadow cannot reach the player's view
 *    are skipped as well).
 *
 * The extruded frustum is derived from the player's view planes and the direction to the light:
 * half-spaces facing the light plus the edge planes created by sweeping the view frustum along
 * the light direction.
 */
public class ClippingHelperShadow extends ClippingHelper
{
    private static final int MAX_PLANES = 32;
    private static final int[][] NEIGHBORS = new int[][] {
        {2, 3, 4, 5},
        {0, 1, 4, 5},
        {0, 1, 2, 3}
    };

    private final float[][] planes = new float[MAX_PLANES][4];
    private int planeCount;
    private double cameraX;
    private double cameraY;
    private double cameraZ;

    public ClippingHelperShadow()
    {
        super(new Matrix4f(), new Matrix4f());
    }

    public void update(Matrix4f shadowView, Matrix4f shadowProjection, Matrix4f mainView, Matrix4f mainProjection,
            float lightX, float lightY, float lightZ, boolean advanced)
    {
        this.planeCount = 0;

        ClippingHelper shadow = new ClippingHelper(shadowView, shadowProjection);

        for (Vector4f plane : shadow.getFrustum())
        {
            this.addPlane(plane.getX(), plane.getY(), plane.getZ(), plane.getW());
        }

        if (advanced)
        {
            float len = (float)Math.sqrt((double)(lightX * lightX + lightY * lightY + lightZ * lightZ));

            if (len > 1.0E-6F)
            {
                float lx = lightX / len;
                float ly = lightY / len;
                float lz = lightZ / len;
                ClippingHelper main = new ClippingHelper(mainView, mainProjection);
                this.addAdvancedPlanes(main.getFrustum(), lx, ly, lz);
            }
        }
    }

    private void addAdvancedPlanes(Vector4f[] base, float lx, float ly, float lz)
    {
        float[][] basePlanes = new float[6][4];
        boolean[] isBack = new boolean[6];

        for (int i = 0; i < 6; ++i)
        {
            Vector4f plane = base[i];
            float[] p = basePlanes[i];
            p[0] = plane.getX();
            p[1] = plane.getY();
            p[2] = plane.getZ();
            p[3] = plane.getW();
            float dot = p[0] * lx + p[1] * ly + p[2] * lz;
            boolean back = dot > 0.0F;
            isBack[i] = back;

            if (back || dot == 0.0F)
            {
                this.addPlane(p[0], p[1], p[2], p[3]);
            }
        }

        for (int i = 0; i < 6; ++i)
        {
            if (!isBack[i])
            {
                continue;
            }

            for (int neighbor : NEIGHBORS[i >>> 1])
            {
                if (!isBack[neighbor])
                {
                    this.addEdgePlane(basePlanes[i], basePlanes[neighbor], lx, ly, lz);
                }
            }
        }
    }

    private void addEdgePlane(float[] back, float[] front, float lx, float ly, float lz)
    {
        float ix = back[1] * front[2] - back[2] * front[1];
        float iy = back[2] * front[0] - back[0] * front[2];
        float iz = back[0] * front[1] - back[1] * front[0];
        float len2 = ix * ix + iy * iy + iz * iz;

        if (len2 < 1.0E-12F)
        {
            return;
        }

        float ex = iy * lz - iz * ly;
        float ey = iz * lx - ix * lz;
        float ez = ix * ly - iy * lx;

        float ixbx = iy * back[2] - iz * back[1];
        float ixby = iz * back[0] - ix * back[2];
        float ixbz = ix * back[1] - iy * back[0];
        float fxix = front[1] * iz - front[2] * iy;
        float fxiy = front[2] * ix - front[0] * iz;
        float fxiz = front[0] * iy - front[1] * ix;

        float wb = -front[3];
        float wf = -back[3];
        float px = (ixbx * wb + fxix * wf) / len2;
        float py = (ixby * wb + fxiy * wf) / len2;
        float pz = (ixbz * wb + fxiz * wf) / len2;

        float d = ex * px + ey * py + ez * pz;
        this.addPlane(ex, ey, ez, -d);
    }

    private void addPlane(float x, float y, float z, float w)
    {
        if (this.planeCount < MAX_PLANES)
        {
            float[] plane = this.planes[this.planeCount++];
            plane[0] = x;
            plane[1] = y;
            plane[2] = z;
            plane[3] = w;
        }
    }

    @Override
    public void setCameraPosition(double camX, double camY, double camZ)
    {
        this.cameraX = camX;
        this.cameraY = camY;
        this.cameraZ = camZ;
    }

    @Override
    public boolean isBoundingBoxInFrustum(AxisAlignedBB box)
    {
        if (this.disabled)
        {
            return true;
        }

        float x1 = (float)(box.minX - this.cameraX);
        float y1 = (float)(box.minY - this.cameraY);
        float z1 = (float)(box.minZ - this.cameraZ);
        float x2 = (float)(box.maxX - this.cameraX);
        float y2 = (float)(box.maxY - this.cameraY);
        float z2 = (float)(box.maxZ - this.cameraZ);

        for (int i = 0; i < this.planeCount; ++i)
        {
            float[] p = this.planes[i];

            if (p[0] * x1 + p[1] * y1 + p[2] * z1 + p[3] <= 0.0F
                    && p[0] * x2 + p[1] * y1 + p[2] * z1 + p[3] <= 0.0F
                    && p[0] * x1 + p[1] * y2 + p[2] * z1 + p[3] <= 0.0F
                    && p[0] * x2 + p[1] * y2 + p[2] * z1 + p[3] <= 0.0F
                    && p[0] * x1 + p[1] * y1 + p[2] * z2 + p[3] <= 0.0F
                    && p[0] * x2 + p[1] * y1 + p[2] * z2 + p[3] <= 0.0F
                    && p[0] * x1 + p[1] * y2 + p[2] * z2 + p[3] <= 0.0F
                    && p[0] * x2 + p[1] * y2 + p[2] * z2 + p[3] <= 0.0F)
            {
                return false;
            }
        }

        return true;
    }
}
